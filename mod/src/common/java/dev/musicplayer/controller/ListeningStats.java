package dev.musicplayer.controller;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import dev.musicplayer.Env;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.model.Track;
import java.io.*;
import java.util.zip.*;
import java.nio.file.*;
import java.util.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Daily aggregates only. Listening time uses monotonic elapsed time, excluding pauses and seeks. */
public final class ListeningStats {
    private static final Gson JSON=new Gson();
    private static final Map<String,Map<String,Entry>> days=new HashMap<>();
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(r -> {
        Thread t=new Thread(r,"overtone-stats");t.setDaemon(true);return t;
    });
    private static final AtomicBoolean saving=new AtomicBoolean();
    private static boolean loaded;
    private static Map<String,Map<String,Entry>> pending=new HashMap<>();
    private static long lastRefresh;
    private static final class Archive {
        final Map<String,Map<String,Entry>> data=new HashMap<>();
        final Set<String> imports=new TreeSet<>();
    }
    private static long last, lastSave, session, remainder;
    private static Track previous;
    private static boolean playing;
    private static class Entry {
        String title,artist,genre,credits;
        Entry() {}
        long ms,plays;
        Entry(Track t) {title=t.title();artist=t.artist();genre=t.genre();credits=t.credits();}
    }
    public record Summary(long ms,long plays,List<Map.Entry<String,Long>> songs,List<Map.Entry<String,Long>> artists) {}
    static Path dataHome(String os,Path home,String roaming,String xdg){
        String name=os.toLowerCase(Locale.ROOT);
        if(name.startsWith("mac") || name.startsWith("darwin"))
            return home.resolve("Library/Application Support");
        if(name.startsWith("windows"))
            return roaming!=null && !roaming.isBlank()?Path.of(roaming):home.resolve("AppData/Roaming");
        if(xdg!=null && !xdg.isBlank())try{
            Path path=Path.of(xdg);
            if(path.isAbsolute())return path;
        }catch(InvalidPathException ignored){}
        return home.resolve(".local/share");
    }
    private static final String RELATIVE="Overtone/statistics/overtone-stats.bin.gz";
    private static final Path FILE=dataHome(System.getProperty("os.name",""),Path.of(System.getProperty("user.home")),
            System.getenv("APPDATA"),System.getenv("XDG_DATA_HOME")).resolve(RELATIVE);
    private static Path file(){return FILE;}
    private static Path oldFile(){
        String base=System.getenv("APPDATA");
        Path home=base!=null && !base.isBlank()?Path.of(base):Path.of(System.getProperty("user.home"),".local","share");
        return home.resolve(RELATIVE);
    }
    static {Runtime.getRuntime().addShutdownHook(new Thread(() -> {
        IO.shutdown();
        try {IO.awaitTermination(3,TimeUnit.SECONDS);} catch(InterruptedException ignored) {}
        save();
    },"overtone-stats-save"));}
    private static synchronized void load(){
        if(loaded)return;
        try {
            Files.createDirectories(file().getParent());
            Archive archive;
            try(var channel=lockChannel();var lock=channel.lock()){
                archive=current();
                importLocal(archive);
            }
            days.putAll(archive.data);
            loaded=true;
            lastRefresh=System.nanoTime();
        } catch(Exception e){
            MusicPlayerMod.LOGGER.warn("Could not load shared listening stats",e);
            loaded=true; // Keep new listens in memory and retry from the writer.
            retryImport=true;
        }
    }
    private static boolean retryImport;
    private static java.nio.channels.FileChannel lockChannel()throws IOException{
        return java.nio.channels.FileChannel.open(file().resolveSibling("stats.lock"),
                StandardOpenOption.CREATE,StandardOpenOption.WRITE);
    }
    private static Archive current()throws IOException{
        if(!Files.notExists(file()))return readArchive(file());
        Path old=oldFile();
        if(!file().equals(old) && Files.isRegularFile(old)){
            // Keep the import ledger too, so the per-instance backup is not counted twice.
            Archive previous=readArchive(old);
            writeArchive(previous);
            return previous;
        }
        return new Archive();
    }
    private static void importLocal(Archive archive)throws IOException{
        Path source=Env.configDir().resolve("overtone-stats.bin.gz");
        boolean binary=Files.isRegularFile(source);
        if(!binary)source=Env.configDir().resolve("overtone-stats.json");
        if(!Files.isRegularFile(source) || Files.exists(file()) && Files.isSameFile(source,file()))return;
        String key;
        try(var in=Files.newInputStream(source)){
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer=new byte[8192];
            for(int n;(n=in.read(buffer))!=-1;)digest.update(buffer,0,n);
            key=HexFormat.of().formatHex(digest.digest());
        }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        if(archive.imports.contains(key))return;
        try {
            Map<String,Map<String,Entry>> local=binary?readArchive(source).data:
                    JSON.fromJson(Files.readString(source),new TypeToken<Map<String,Map<String,Entry>>>(){}.getType());
            if(local==null)return;
            local.forEach((date,rows)->{
                LocalDate.parse(date);
                rows.values().forEach(e->{if(e.ms<0 || e.plays<0)throw new IllegalArgumentException();});
            });
            merge(archive.data,local);
        }catch(Exception e){
            MusicPlayerMod.LOGGER.warn("Cannot import local listening stats",e);
            return;
        }
        archive.imports.add(key);
        writeArchive(archive);
    }
    private static void merge(Map<String,Map<String,Entry>> dest,Map<String,Map<String,Entry>> changes){
        changes.forEach((date,day)->{
            var target=dest.computeIfAbsent(date,k->new HashMap<>());
            day.forEach((id,in)->{
                Entry out=target.computeIfAbsent(id,k->new Entry());
                out.ms+=in.ms;out.plays+=in.plays;
                out.artist=in.artist;out.title=in.title;
                if(!safe(in.genre).isBlank())out.genre=in.genre;
                if(!safe(in.credits).isBlank())out.credits=in.credits;
            });
        });
    }
    private static void record(Map<String,Map<String,Entry>> map,String date,String id,Track t,long ms,boolean play){
        Entry e=map.computeIfAbsent(date,k->new HashMap<>()).computeIfAbsent(id,k->new Entry(t));
        if(!safe(t.genre()).isBlank())e.genre=t.genre();
        if(!safe(t.credits()).isBlank())e.credits=t.credits();
        e.ms+=ms;
        if(play)e.plays++;
    }
    // A repeat can reuse exactly the same Track object. Pauses and seeks do not start a new play.
    static synchronized void start(Track t){
        previous=t;
        playing=false;
        session=0;
        remainder=0;
    }
    static synchronized void tick(Track t,boolean active,boolean enabled) {
        long now=System.nanoTime();
        long elapsed=Math.clamp(now-last,0L,2_000_000_000L);
        last=now;
        if(!enabled || t==null){
            if(previous!=null)start(null);
        }else{
            if(previous!=t)start(t);
            if(playing && active){
                // Keep fractional milliseconds across ticks instead of losing up to 1 ms per tick.
                long nanos=elapsed+remainder;
                remainder=nanos%1_000_000L;
                long delta=nanos/1_000_000L;
                if(delta>0){
                    var end=LocalDateTime.now();
                    load();
                    recordInterval(t,end,delta);
                }
            }
            playing=active;
        }
        if(!pending.isEmpty() && (lastSave==0 || now-lastSave>=30_000_000_000L)){
            lastSave=now;
            schedule();
        }
    }
    private static void recordInterval(Track t,LocalDateTime end,long delta){
        LocalDate date=end.toLocalDate();
        long today=Math.min(delta,end.toLocalTime().toNanoOfDay()/1_000_000L);
        if(delta>today)count(t,date.minusDays(1),delta-today);
        if(today>0)count(t,date,today);
    }
    private static void count(Track t,LocalDate day,long delta){
        String date=day.toString(),id=(t.provider()==null?"yandex":t.provider())+":"+t.id();
        long threshold=t.durationMs()>0?Math.clamp(t.durationMs()/2,1L,30000L):30000L;
        boolean play=session<threshold && session+delta>=threshold;
        record(days,date,id,t,delta,play);
        record(pending,date,id,t,delta,play);
        session+=delta;
    }
    private static void schedule(){
        if(!IO.isShutdown() && saving.compareAndSet(false,true)){
            try{IO.execute(()->{try{save();}finally{saving.set(false);}});}
            catch(RejectedExecutionException closing){saving.set(false);} // The shutdown hook flushes pending data.
        }
    }
    private static void refresh(){
        load();
        long now=System.nanoTime();
        if(now-lastRefresh>5000000000L){lastRefresh=now;schedule();}
    }
    // Each new catalog index is followed by metadata only on its first use.
    private record Song(String id,String title,String artist,String genre,String credits){}
    private record Row(Song song,long ms,long plays){}
    private static final int MAGIC=0x4f545301;
    private static void put(DataOutputStream out,long n)throws IOException{
        if(n<0)throw new IOException("Negative counter");
        while(n>=128){out.writeByte((int)n | 128);n>>>=7;}
        out.writeByte((int)n);
    }
    private static long get(DataInputStream in)throws IOException{
        long n=0;
        for(int shift=0;shift<63;shift+=7){
            int b=in.readUnsignedByte();
            n|=(long)(b&127)<<shift;
            if(b<128)return n;
        }
        throw new IOException("Invalid counter");
    }
    private static Archive readArchive(Path path)throws IOException{
        var archive=new Archive();
        var data=archive.data;
        var catalog=new ArrayList<Song>();
        try(var in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(path))))){
            int version=in.readInt();
            if(version==MAGIC+1){
                for(long i=get(in);i>0;i--)archive.imports.add(in.readUTF());
            }else if(version!=MAGIC)throw new IOException("Unknown stats format");
            for(long d=get(in);d>0;d--){
                var day=new HashMap<String,Entry>();
                data.put(LocalDate.ofEpochDay(in.readInt()).toString(),day);
                for(long i=get(in);i>0;i--){
                    int id=Math.toIntExact(get(in));
                    if(id==catalog.size())catalog.add(new Song(in.readUTF(),in.readUTF(),in.readUTF(),in.readUTF(),in.readUTF()));
                    Song song=catalog.get(id);
                    Entry e=new Entry();
                    e.title=song.title;e.artist=song.artist;e.genre=song.genre;e.credits=song.credits;
                    e.ms=get(in);e.plays=get(in);
                    day.put(song.id,e);
                }
            }
            if(in.read()!=-1)throw new IOException("Unexpected stats data");
        }
        return archive;
    }
    private static String safe(String s){return s==null?"":s;}

    // A single malformed local tag must not prevent every day's data from being saved.
    // DataOutput.writeUTF has a 65,535-byte limit and encodes supplementary characters in six bytes.
    private static String archiveText(String value) {
        String text = safe(value);
        if (text.length() <= 65535 / 3) return text;
        int bytes = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            bytes += cp > 0xffff ? 6 : cp > 0x7ff ? 3 : cp == 0 || cp > 0x7f ? 2 : 1;
            if (bytes > 65535) return text.substring(0, i);
            i += Character.charCount(cp);
        }
        return text;
    }
    private static final Object WRITE_LOCK=new Object();
    private static void save(){
        synchronized(WRITE_LOCK){
            Map<String,Map<String,Entry>> batch;
            synchronized(ListeningStats.class){
                if(!loaded)return;
                batch=pending;
                pending=new HashMap<>();
            }
            boolean committed=false;
            try {
                Files.createDirectories(file().getParent());
                Archive archive;
                try(var channel=lockChannel();var lock=channel.lock()){
                    archive=current();
                    if(retryImport){importLocal(archive);retryImport=false;}
                    if(!batch.isEmpty()){
                        merge(archive.data,batch);
                        writeArchive(archive);
                    }
                    committed=true;
                }
                synchronized(ListeningStats.class){
                    days.clear();
                    days.putAll(archive.data);
                    merge(days,pending);
                }
            }catch(Exception e){
                if(!committed)synchronized(ListeningStats.class){merge(pending,batch);}
                MusicPlayerMod.LOGGER.warn("Could not sync listening stats",e);
            }
        }
    }
    private static void writeArchive(Archive archive)throws IOException{
        var snapshot=new TreeMap<String,List<Row>>();
        archive.data.forEach((date,day)->{
                var rows=new ArrayList<Row>(day.size());
                day.forEach((id,e)->rows.add(new Row(new Song(id,archiveText(e.title),archiveText(e.artist),archiveText(e.genre),archiveText(e.credits)),e.ms,e.plays)));
                snapshot.put(date,rows);
            });
        Path tmp=null;
        try {
            Files.createDirectories(file().getParent());
            tmp=Files.createTempFile(file().getParent(),"overtone-stats-",".tmp");
            try(var out=new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp))))){
                var catalog=new HashMap<Song,Integer>();
                out.writeInt(MAGIC+1);
                put(out,archive.imports.size());
                for(String key:archive.imports)out.writeUTF(key);
                put(out,snapshot.size());
                for(var day:snapshot.entrySet()){
                    out.writeInt((int)LocalDate.parse(day.getKey()).toEpochDay());
                    put(out,day.getValue().size());
                    for(Row row:day.getValue()){
                        Song song=row.song;
                        Integer id=catalog.putIfAbsent(song,catalog.size());
                        if(id==null){
                            put(out,catalog.size()-1);
                            out.writeUTF(song.id);out.writeUTF(song.title);out.writeUTF(song.artist);
                            out.writeUTF(song.genre);out.writeUTF(song.credits);
                        }else put(out,id);
                        put(out,row.ms);put(out,row.plays);
                    }
                }
            }
            try{Files.move(tmp,file(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException ex){Files.move(tmp,file(),StandardCopyOption.REPLACE_EXISTING);}
        }finally{
            if(tmp!=null)try{Files.deleteIfExists(tmp);}catch(IOException ignored){}
        }
    }
    private static List<Map.Entry<String,Long>> top(Map<String,Long> totals){
        return totals.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey())).limit(10).toList();
    }
    private static void rank(Entry e,Map<String,Long> songs,Map<String,Long> artists){
        String artist=safe(e.artist).strip(),title=safe(e.title).strip();
        if(title.isEmpty())title="—";
        songs.merge(artist.isEmpty()?title:artist+" · "+title,e.ms,Long::sum);
        String credits=safe(e.credits).isBlank()?artist:e.credits;
        if(credits.indexOf('\n')<0){
            if(!credits.isBlank())artists.merge(credits.strip(),e.ms,Long::sum);
        }else{
            var seen=new HashSet<String>();
            for(String raw:credits.split("\n")){
                String name=raw.strip();
                if(!name.isEmpty() && seen.add(name))artists.merge(name,e.ms,Long::sum);
            }
        }
    }
    public static synchronized Summary summary(int period){
        refresh();
        LocalDate now=LocalDate.now();
        String until=now.toString(),since=period==0?"":now.minusDays(period-1).toString();
        Map<String,Long> tracks=new HashMap<>(),artists=new HashMap<>();
        long ms=0,plays=0;
        for(var day:days.entrySet()){
            if(day.getKey().compareTo(since)<0 || day.getKey().compareTo(until)>0)continue;
            for(Entry e:day.getValue().values()){
                if(e.ms<=0)continue;
                ms+=e.ms;plays+=e.plays;
                rank(e,tracks,artists);
            }
        }
        return new Summary(ms,plays,top(tracks),top(artists));
    }

    public record Year(Summary totals,int tracks,int artists,int days,int streak,LocalDate first,
                       LocalDate peak,long peakMs,long[] months,List<Map.Entry<String,Long>> genres,long tagged){}
    public static List<Integer> years(){
        // A recap is a snapshot. Include other instances' writes before choosing its years.
        // Never acquire WRITE_LOCK while holding the class monitor.
        boolean alreadyLoaded;
        synchronized(ListeningStats.class){alreadyLoaded=loaded;load();}
        if(alreadyLoaded)save();
        synchronized(ListeningStats.class){
            var years=new TreeSet<Integer>(Comparator.reverseOrder());
            days.forEach((date,entries)->{
                if(entries.values().stream().anyMatch(e->e.ms>0))years.add(LocalDate.parse(date).getYear());
            });
            return List.copyOf(years);
        }
    }
    public static synchronized Year annual(int year){
        load();
        Map<String,Long> songs=new HashMap<>(),artists=new HashMap<>(),genres=new HashMap<>();
        long ms=0,plays=0,peakMs=0,tagged=0;
        long[] months=new long[12];
        int count=0,run=0,streak=0;
        LocalDate first=null,prev=null,peak=null;
        for(String key:new TreeSet<>(days.keySet())){
            LocalDate date=LocalDate.parse(key);
            if(date.getYear()!=year)continue;
            long total=0;
            for(Entry e:days.get(key).values()){
                if(e.ms<=0)continue;
                total+=e.ms;plays+=e.plays;
                rank(e,songs,artists);
                if(!safe(e.genre).isBlank()){
                    genres.merge(e.genre.trim().toLowerCase(Locale.ROOT),e.ms,Long::sum);
                    tagged+=e.ms;
                }
            }
            if(total==0)continue;
            if(first==null)first=date;
            if(total>peakMs){peakMs=total;peak=date;}
            run=date.minusDays(1).equals(prev)?run+1:1;
            prev=date;streak=Math.max(streak,run);
            count++;ms+=total;months[date.getMonthValue()-1]+=total;
        }
        return new Year(new Summary(ms,plays,top(songs),top(artists)),songs.size(),artists.size(),count,
                streak,first,peak,peakMs,months,top(genres),tagged);
    }
}
