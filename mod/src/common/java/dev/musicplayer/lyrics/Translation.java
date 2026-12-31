package dev.musicplayer.lyrics;

import com.google.gson.*;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.config.PlayerConfig.Translator;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.net.SafeHttp;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

public final class Translation {
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(r -> {
        Thread t=new Thread(r,"overtone-translation");t.setDaemon(true);return t;
    });
    private static final SafeHttp GOOGLE=new SafeHttp(Set.of("translate.googleapis.com"),Duration.ofSeconds(10));
    private static final String URL="https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=ru&dt=t";
    private static volatile List<LyricLine> source;
    private static volatile List<String> translated=List.of();
    private static volatile String status="";
    private static volatile int revision;
    private static final SafeHttp MEMORY=new SafeHttp(Set.of("api.mymemory.translated.net"),Duration.ofSeconds(12));
    private static final Map<String,String> CACHE=new LinkedHashMap<>(512,0.75f,true){
        protected boolean removeEldestEntry(Map.Entry<String,String> entry){return size()>2500;}
    };
    private static Translator service;
    private static volatile long memoryLimit;
    private static volatile long retryAfter;
    public static String status(){return status;}
    public static List<String> lines(List<LyricLine> lyrics){
        return source==lyrics && PlayerConfig.get().translateLyrics ? translated : List.of();
    }
    public static String line(List<LyricLine> lyrics,int i){
        var a=lines(lyrics);
        return i>=0 && i<a.size()?a.get(i):"";
    }
    public static synchronized void tick(List<LyricLine> lyrics) {
        PlayerConfig cfg=PlayerConfig.get();
        if(!cfg.translateLyrics || lyrics.isEmpty()) lyrics=null;
        if(source==lyrics && service==cfg.translator)return;
        int id=++revision;
        service=cfg.translator;
        translated=List.of();
        source=lyrics;
        status="";
        if(lyrics==null)return;
        var list=lyrics;
        Translator selected=service;
        status="translation.wait";
        IO.execute(() -> translate(id,list,selected));
    }
    private static void translate(int id,List<LyricLine> list,Translator selected) {
        if(id!=revision)return;
        Map<String,String> words=new LinkedHashMap<>();
        for(var l:list){
            String text=l.text().strip();
            if(text.codePoints().anyMatch(Character::isLetter) && text.codePoints().noneMatch(c -> Character.UnicodeScript.of(c)==Character.UnicodeScript.CYRILLIC))
                words.put(text,"");
        }
        try {
            List<String> unique=new ArrayList<>();
            for(String text:words.keySet()){
                String hit=CACHE.get(selected.name()+":"+text);
                if(hit==null)unique.add(text);else words.put(text,hit);
            }
            if(id==revision && unique.size()!=words.size())publish(id,list,words);
            boolean memory=selected==Translator.MYMEMORY;
            for(int i=0;i<unique.size();) {
                var cfg=PlayerConfig.get();
                if(id!=revision || !cfg.translateLyrics || cfg.translator!=selected)return;
                int start=i,len=0;
                while(i<unique.size() && i-start<32) {
                    int size=unique.get(i).getBytes(StandardCharsets.UTF_8).length;
                    if(len+size>(memory?490:2300))break;
                    len+=size+1;
                    i++;
                }
                if(start==i){i++;continue;}
                List<String> batch=unique.subList(start,i);
                List<String> result=switch(selected){
                    case LOCAL -> localRequest(batch);
                    case GOOGLE -> google(batch);
                    case MYMEMORY -> myMemory(batch);
                };
                if(result.size()!=batch.size())throw new IllegalStateException("line count");
                for(int k=0;k<batch.size();k++){
                    String value=result.get(k).strip();
                    words.put(batch.get(k),value);
                    CACHE.put(selected.name()+":"+batch.get(k),value);
                }
                if(id!=revision)return;
                publish(id,list,words);
            }
            finish(id,"");
        } catch(Exception e) {
            finish(id,selected==Translator.LOCAL?"translation.local_error":
                    System.currentTimeMillis()<(selected==Translator.MYMEMORY?memoryLimit:retryAfter)?"translation.limit":"translation.failed");
        }
    }
    private static synchronized void finish(int id,String message) {
        if (id == revision) status = message;
    }
    private static void publish(int id,List<LyricLine> list,Map<String,String> words) {
        var result = list.stream().map(l -> words.getOrDefault(l.text().strip(),"")).toList();
        // The player can change songs or translation services while a request is in flight.
        synchronized (Translation.class) {
            if (id == revision && source == list) translated = result;
        }
    }
    private static List<String> myMemory(List<String> batch)throws Exception {
        if(System.currentTimeMillis()<memoryLimit)throw new IllegalStateException();
        String q=URLEncoder.encode(String.join("\n",batch),StandardCharsets.UTF_8);
        var r=MEMORY.send("GET","https://api.mymemory.translated.net/get?langpair=autodetect%7Cru&mt=1&q="+q,
                Map.of("Accept","application/json","User-Agent","Overtone Minecraft"));
        if(r.status()==429)memoryLimit=System.currentTimeMillis()+300000;
        if(r.status()!=200)throw new IllegalStateException();
        var result=JsonParser.parseString(r.body()).getAsJsonObject();
        int code=result.get("responseStatus").getAsInt();
        if(code==429 || (result.has("quotaFinished") && !result.get("quotaFinished").isJsonNull() && result.get("quotaFinished").getAsBoolean()))
            memoryLimit=System.currentTimeMillis()+300000;
        if(code!=200 || System.currentTimeMillis()<memoryLimit)throw new IllegalStateException();
        return result.getAsJsonObject("responseData").get("translatedText").getAsString().strip().lines().toList();
    }
    private static List<String> google(List<String> batch)throws Exception {
        if(System.currentTimeMillis()<retryAfter)throw new IllegalStateException();
        String body="q="+URLEncoder.encode(String.join("\n",batch),StandardCharsets.UTF_8);
        var r=GOOGLE.send("POST",URL,Map.of("Content-Type","application/x-www-form-urlencoded; charset=UTF-8"),body);
        if(r.status()==429)retryAfter=System.currentTimeMillis()+300000;
        if(r.status()!=200)throw new IllegalStateException();
        StringBuilder text=new StringBuilder();
        for(JsonElement part:JsonParser.parseString(r.body()).getAsJsonArray().get(0).getAsJsonArray())
            if(part.isJsonArray() && part.getAsJsonArray().get(0).isJsonPrimitive())text.append(part.getAsJsonArray().get(0).getAsString());
        return text.toString().strip().lines().toList();
    }
    private static List<String> localRequest(List<String> batch)throws Exception {
        JsonObject body=new JsonObject();
        body.add("q",new Gson().toJsonTree(batch));
        body.addProperty("source","auto");body.addProperty("target","ru");
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:5000/translate")).timeout(Duration.ofSeconds(45))
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        var r=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build().send(request,HttpResponse.BodyHandlers.ofString());
        if(r.statusCode()!=200)throw new IllegalStateException();
        List<String> out=new ArrayList<>();
        for(var item:JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonArray("translatedText"))out.add(item.getAsString());
        return out;
    }
}
