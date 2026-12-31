package dev.musicplayer.provider;

import com.google.gson.*;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.controller.PlayerController;
import dev.musicplayer.controller.Diagnostics;
import dev.musicplayer.model.Track;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Ynison v1. Socket callbacks only publish snapshots. Gameplay changes run on the client tick. */
public final class YnisonDevice {
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final YandexMusicProvider ym;
    private Link link;
    private long retryAt, lastPing, lastReport;
    private int failures;
    private boolean reconnect;
    private String state = "connecting";
    private static long clock() { return System.nanoTime() / 1_000_000L; }

    public String statusKey() { return "ym.link." + state; }
    public void reconnect() { reconnect = true; state = "connecting"; }

    // Retry rapidly after a short outage, then back off when the service stays offline.
    static long retryDelay(int failures) { return Math.min(30_000L, 1_000L << Math.clamp(failures, 0, 5)); }
    private String selected = "", lastVersion = "", volumeVersion = "";
    private JsonObject queue;
    private CompletableFuture<List<Track>> pending;
    private boolean active, paused, reportedPaused, apply;
    private long position;
    private float lastVolume;
    private int index;
    private Track owned, pendingFor;
    private volatile Track local;
    private volatile boolean seeked;
    private volatile boolean receiving;
    private boolean pendingStart, publish;
    private String pendingSid="", pendingSeed="", pendingBatch="", queueRev="";
    private List<String> lastQueue=List.of();
    private long checked, claimUntil;
    public void localStart(Track t) { if (!receiving && PlayerConfig.get().ymRemote) local=t; }
    public void localSeek() { if (!receiving) seeked=true; }

    private static JsonObject child(JsonObject o,String key) {
        return o!=null && o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : new JsonObject();
    }
    private static JsonObject wave(JsonObject q) { return child(child(q,"queue"),"wave_queue"); }
    private static JsonObject session(JsonObject q) { return child(child(wave(q),"entity_options"),"wave_entity_optional"); }
    private static String sessionId(JsonObject q) {
        String sid=str(session(q),"session_id");
        if (sid.isBlank()) sid=str(child(child(q,"adding_options_optional"),"radio_options"),"session_id");
        return sid.matches("[a-zA-Z0-9_:.~-]{1,256}") ? sid : "";
    }
    private static List<String> window(JsonObject q,int idx) {
        JsonArray list=q.getAsJsonArray("playable_list");
        List<String> ids=new ArrayList<>();
        for(int i=Math.max(0,idx-10);i<Math.min(idx+100,list.size());i++) {
            String id=trackId(list,i);
            if(!id.isEmpty()) ids.add(id);
        }
        JsonObject w=wave(q);
        if(w.has("recommended_playable_list") && w.get("recommended_playable_list").isJsonArray()) {
            JsonArray more=w.getAsJsonArray("recommended_playable_list");
            for(int i=0;i<more.size() && ids.size()<110;i++) {
                String id=trackId(more,i);
                if(!id.isEmpty() && !ids.contains(id)) ids.add(id);
            }
        }
        return ids;
    }

    YnisonDevice(YandexMusicProvider ym) { this.ym = ym; }

    private static JsonObject obj(Object... pairs) {
        JsonObject o = new JsonObject();
        for (int i = 0; i < pairs.length; i += 2) {
            String key = (String) pairs[i];
            Object v = pairs[i+1];
            if (v instanceof JsonElement el) o.add(key, el);
            else if (v instanceof Boolean b) o.addProperty(key, b);
            else if (v instanceof Number n) o.addProperty(key, n);
            else o.addProperty(key, v.toString());
        }
        return o;
    }

    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static long number(JsonObject o, String k, long fallback) {
        try { return Long.parseLong(str(o,k)); } catch (NumberFormatException ignored) { return fallback; }
    }

    private static JsonObject hello(String id, float volume) {
        JsonObject device = obj("info", obj("deviceId", id, "title", "Overtone · Minecraft", "type", "WEB",
                "appName", "Overtone", "appVersion", Diagnostics.modVersion()),
                "capabilities", obj("canBePlayer", true, "canBeRemoteController", false, "volumeGranularity", 100),
                "volume", volume, "volumeInfo", obj("volume", volume));
        JsonObject state = obj("status", obj("paused", true, "playbackSpeed", 1, "version", obj("deviceId",id)),
                "playerQueue", obj("entityType","VARIOUS","currentPlayableIndex",-1,
                "options",obj("repeatMode","NONE"),"version",obj("deviceId",id),"fromOptional",""));
        return obj("updateFullState",obj("device",device,"playerState",state,"isCurrentlyActive",false));
    }

    private static final class Link {
        final String token, id;
        final float initialVolume;
        private JsonObject incoming, devices;
        volatile WebSocket socket;
        volatile boolean closed, ready;
        volatile long seen = clock(), opened = seen, missingSince = -1;
        volatile boolean listed, confirmed;

        String problem(long now) {
            if (closed) return "closed";
            if (!confirmed && now - opened > 15_000) return "registration timeout";
            long absent = missingSince;
            if (absent >= 0 && now - absent > 5_000) return "device missing";
            if (now - seen > 30_000) return "heartbeat timeout";
            return null;
        }

        synchronized void receive(JsonObject frame) {
            long now = clock();
            seen = now;
            boolean player = frame.has("player_state") && frame.get("player_state").isJsonObject();
            boolean roster = frame.has("devices") && frame.get("devices").isJsonArray();
            boolean localActive = id.equals(str(frame, "active_device_id_optional"));
            if (!player && !roster && !frame.has("active_device_id_optional")) return;
            if (roster) {
                boolean found = false;
                int recognized = 0;
                for (JsonElement item : frame.getAsJsonArray("devices")) {
                    if (!item.isJsonObject()) continue;
                    JsonObject d = item.getAsJsonObject();
                    String key = str(child(d,"info"),"device_id");
                    if (key.isEmpty()) key = str(d,"device_id");
                    if (!key.isEmpty()) recognized++;
                    if (id.equals(key)) { found = true; break; }
                }
                if (found) { listed = true; missingSince = -1; }
                else if ((recognized > 0 || frame.getAsJsonArray("devices").isEmpty()) && missingSince < 0) {
                    listed = false;
                    missingSince = now;
                }
            }
            if (localActive && !roster) { listed = true; missingSince = -1; }
            if (listed && !confirmed) {
                confirmed = true;
                MusicPlayerMod.LOGGER.info("Ynison: Overtone registered");
            }
            ready = true;
            // A volume-only update must not erase a pending track change between game ticks.
            if (player) {
                if (roster) devices = null;
                incoming = frame;
            } else devices = frame;
        }
        private CompletableFuture<?> writes = CompletableFuture.completedFuture(null);

        Link(String token, String id, float volume) {
            this.token = token;
            this.id = id;
            initialVolume = volume;
        }

        void connect(JsonObject redirect) {
            if (closed) return;
            String url = "wss://ynison.music.yandex.ru/redirector.YnisonRedirectService/GetRedirectToYnison";
            JsonObject info = obj("Ynison-Device-Id",id,"Ynison-Device-Info",
                    obj("app_name","Overtone","app_version",Diagnostics.modVersion(),"type","1").toString());
            if (redirect != null) {
                String host = str(redirect,"host");
                URI uri = URI.create("wss://" + host + "/ynison_state.YnisonStateService/PutYnisonState");
                String domain = uri.getHost();
                if (domain == null || uri.getRawUserInfo() != null ||
                        !(domain.endsWith(".yandex.ru") || domain.endsWith(".yandex.net") || domain.endsWith(".yandex.com")))
                    throw new IllegalArgumentException("Invalid redirect");
                url = uri.toString();
                info.addProperty("Ynison-Redirect-Ticket",str(redirect,"redirect_ticket"));
                info.addProperty("Ynison-Session-Id",str(redirect,"session_id"));
            }
            String encoded = URLEncoder.encode(info.toString(),StandardCharsets.UTF_8).replace("+","%20");
            CLIENT.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(12))
                    .header("Origin","https://music.yandex.ru").header("Authorization","OAuth " + token)
                    .subprotocols("Bearer","v2",encoded)
                    .buildAsync(URI.create(url),new WebSocket.Listener() {
                        final StringBuilder buffer = new StringBuilder();
                        boolean redirected;
                        public void onOpen(WebSocket ws) {
                            if (closed) { ws.abort(); return; }
                            socket = ws;
                            if (closed) { ws.abort(); return; }
                            opened = seen = clock();
                            if (redirect != null) send(hello(id,initialVolume));
                            ws.request(1);
                        }
                        public CompletionStage<?> onText(WebSocket ws, CharSequence part, boolean last) {
                            seen = clock();
                            if (buffer.length()+part.length() > 8_000_000) { close(); return null; }
                            buffer.append(part);
                            if (last && !closed) {
                                JsonObject frame = JsonParser.parseString(buffer.toString()).getAsJsonObject();
                                buffer.setLength(0);
                                if (redirect == null) {
                                    connect(frame);
                                    redirected = true;
                                    ws.abort();
                                    return null;
                                }
                                receive(frame);
                            }
                            ws.request(1);
                            return null;
                        }
                        public CompletionStage<?> onPing(WebSocket ws, java.nio.ByteBuffer data) {
                            seen = clock(); ws.request(1); return null;
                        }
                        public CompletionStage<?> onPong(WebSocket ws, java.nio.ByteBuffer data) {
                            seen = clock(); ws.request(1); return null;
                        }
                        public void onError(WebSocket ws, Throwable e) { if (!redirected) fail(e); }
                        public CompletionStage<?> onClose(WebSocket ws,int code,String reason) {
                            if (!redirected) close();
                            return null;
                        }
                    }).exceptionally(e -> { fail(e); return null; });
        }

        void fail(Throwable e) {
            while (e instanceof CompletionException && e.getCause() != null) e = e.getCause();
            if (!closed) {
                // Never log the request, redirect ticket, headers or a server-provided message.
                String reason = e instanceof java.net.http.WebSocketHandshakeException handshake
                        ? "HTTP " + handshake.getResponse().statusCode() : e.getClass().getSimpleName();
                MusicPlayerMod.LOGGER.warn("Ynison connection failed: {}", reason);
            }
            close();
        }
        void close() {
            closed = true;
            WebSocket ws = socket;
            if (ws != null) ws.abort();
        }
        synchronized void send(JsonObject message) {
            message.addProperty("rid",UUID.randomUUID().toString());
            if (!message.has("updateFullState")) message.addProperty("playerActionTimestampMs",Long.toString(System.currentTimeMillis()));
            String text = message.toString();
            WebSocket ws = socket;
            writes = writes.thenCompose(v -> ws.sendText(text,true)).orTimeout(10,TimeUnit.SECONDS)
                    .exceptionally(e -> { fail(e); return null; });
        }
    }

    private void release(PlayerController ctl, boolean pause) {
        if (pause && owned != null && ctl.current == owned) {
            if (ym.buffering()) { ym.stop(); ctl.idle = true; }
            else ym.pause();
        }
        local=null;
        publish=seeked=false;
        claimUntil=0;
        lastQueue=List.of();
        queueRev="";
        active = apply = false;
        selected = lastVersion = volumeVersion = "";
        pending = null;
        pendingFor = null;
        owned = null;
        queue = null;
    }

    public void tick(PlayerController ctl, boolean sharing) {
        PlayerConfig cfg = PlayerConfig.get();
        long now = System.currentTimeMillis(), monotonic = clock();
        boolean manual = reconnect;
        reconnect = false;
        if (!sharing && cfg.ymRemote) ym.retryVerification(manual);
        String token = cfg.ymRemote && !sharing ? ym.ynisonToken() : null;
        try {
            boolean changed = link != null && (!link.token.equals(token) || !link.id.equals(cfg.ymDevice));
            if (manual || changed || token == null) {
                if (link != null) {
                    link.close();
                    link = null;
                    release(ctl,false);
                }
                failures = 0;
                retryAt = 0;
            }
            if (token == null) {
                state = sharing ? "shared" : ym.hasToken() ? "checking" : "login";
                local = null;
                return;
            }
            if (link != null) {
                String problem = link.problem(monotonic);
                if (problem != null) {
                    long wait = retryDelay(failures++);
                    MusicPlayerMod.LOGGER.info("Ynison: {}, retry in {} ms",problem,wait);
                    link.close();
                    link = null;
                    Track queued = local;
                    release(ctl,false);
                    local = queued;
                    retryAt = monotonic + wait;
                }
            }
            if (link == null) {
                if (retryAt != 0 && monotonic < retryAt) { state = "retry"; return; }
                link = new Link(token,cfg.ymDevice,ctl.volume);
                state = "connecting";
                link.connect(null);
                lastPing = monotonic;
            }
            if (!link.ready) return;
            state = link.listed ? "online" : "linked";
            if (link.listed && monotonic - link.opened > 30_000) failures = 0;
            if (monotonic-lastPing >= 10_000) {
                lastPing = monotonic;
                Link currentLink = link;
                currentLink.socket.sendPing(java.nio.ByteBuffer.allocate(0)).orTimeout(8,TimeUnit.SECONDS)
                        .exceptionally(e -> { currentLink.fail(e); return null; });
            }
            JsonObject frame, devices;
            synchronized (link) {
                frame = link.incoming;
                devices = link.devices;
                link.incoming = link.devices = null;
            }
            if (local!=null && local!=ctl.current) local=null;
            if (local != null && local == ctl.current && ctl.engine()==ym && !ctl.idle) {
                if (!active) {
                    link.send(obj("updateActiveDevice",obj("deviceIdOptional",link.id)));
                    claimUntil=now+4000;
                    lastVolume=ctl.volume;
                }
                active=true;
                pending=null;
                pendingFor=null;
                apply=false;
                owned=local;
                selected=owned.id();
                local=null;
                publish=true;
                frame=null;
                devices=null;
            }
            // A local choice made during the metadata lookup wins, even on another platform.
            if (pending != null && pendingFor != ctl.current) {
                release(ctl, false);
                return;
            }
            if (frame != null) accept(ctl,frame);
            if (devices != null) accept(ctl,devices);
            if (!active) return;
            if (pending != null && pending.isDone()) {
                var done = pending;
                pending = null;
                pendingFor = null;
                if (done.isCompletedExceptionally()) {
                    MusicPlayerMod.LOGGER.warn("Ynison: remote queue unavailable");
                    release(ctl,false);
                    return;
                }
                List<Track> tracks = done.getNow(List.of());
                int at=-1;
                for(int i=0;i<tracks.size();i++) if(tracks.get(i).id().equals(selected)){
                    if (at<0 || Math.abs(i-Math.min(index,10))<Math.abs(at-Math.min(index,10))) at=i;
                }
                if (at<0) { release(ctl,false); return; }
                receiving=true;
                try {
                    if (!pendingSid.isEmpty()) ctl.acceptRemoteWave(tracks,at,pendingSid,pendingSeed,pendingBatch,pendingStart);
                    else ctl.acceptRemoteQueue(tracks,at,pendingStart);
                } finally { receiving=false; }
                owned=ctl.current;
                if(pendingStart) apply=true;
                lastQueue=ctl.ynisonQueue().stream().map(Track::id).toList();
                if (!pendingSid.isEmpty() && queue != null && queue.getAsJsonArray("playable_list").size()-index < lastQueue.size())
                    publish=true;
                checked=0;
            }
            if (pending != null || owned == null || ym.buffering()) return;
            if (ctl.current != owned || ctl.engine()!=ym) { release(ctl,false); return; }
            if (apply) {
                apply = false;
                receiving=true;
                try { if (Math.abs(ym.positionMs()-position)>1200) ctl.seekTo(position); }
                finally { receiving=false; }
                if (paused) ym.pause(); else ym.resume();
                reportedPaused = paused;
                lastReport = now;
            }
            if (publish || now-checked>750) {
                checked=now;
                List<Track> tracks=ctl.ynisonQueue();
                List<String> ids=tracks.stream().map(Track::id).toList();
                if (!tracks.isEmpty() && (publish || !ids.equals(lastQueue))) {
                    publish=false;
                    lastQueue=ids;
                    buildQueue(tracks,ctl.ynisonSession(),now);
                    report(true,now);
                }
            }
            if (seeked || reportedPaused == ym.isPlaying() || (ym.isPlaying() && now-lastReport > 10000)) {
                seeked=false;
                report(false,now);
            }
            if (Math.abs(lastVolume-ctl.volume)>0.001f) {
                lastVolume = ctl.volume;
                link.send(obj("updateVolumeInfo",obj("deviceId",link.id,"volumeInfo",
                        obj("volume",lastVolume,"version",version(now)))));
            }
        } catch (RuntimeException e) {
            if (link != null) link.fail(e);
            release(ctl,false);
        }
    }

    private void accept(PlayerController ctl, JsonObject frame) {
        if (!frame.has("active_device_id_optional") && !active) return;
        if (frame.has("active_device_id_optional") && !link.id.equals(str(frame,"active_device_id_optional"))) {
            if (System.currentTimeMillis()<claimUntil) return;
            if (active) release(ctl,true);
            return;
        }
        if (frame.has("active_device_id_optional")) claimUntil=0;
        if (!active) lastVolume = ctl.volume;
        active = true;
        if (frame.has("devices") && frame.get("devices").isJsonArray()) for (JsonElement el : frame.getAsJsonArray("devices")) {
            if (!el.isJsonObject()) continue;
            JsonObject d = el.getAsJsonObject();
            if (!link.id.equals(str(child(d,"info"),"device_id"))) continue;
            JsonObject v = child(d,"volume_info");
            if (!v.has("volume") || !v.get("volume").isJsonPrimitive()) continue;
            String rev = str(child(v,"version"),"version");
            if (!rev.equals(volumeVersion) && !rev.equals("0")) {
                volumeVersion = rev;
                float gain = v.get("volume").getAsFloat();
                if (Float.isFinite(gain)) ctl.setVolume(gain);
                lastVolume = ctl.volume;
            }
        }
        // A partial volume notification has no authority to transfer playback.
        if (!frame.has("active_device_id_optional")) return;
        JsonObject state = child(frame,"player_state");
        JsonObject q = child(state,"player_queue"), status = child(state,"status");
        if (status.size() == 0 || !q.has("playable_list") || !q.get("playable_list").isJsonArray()) return;
        int idx = (int) number(q,"current_playable_index",-1);
        JsonArray list = q.getAsJsonArray("playable_list");
        if (idx < 0 || idx >= list.size()) { release(ctl,true); return; }
        String id = trackId(list,idx);
        if (id.isEmpty()) { release(ctl,true); return; }
        JsonObject ver = child(status,"version"), qv=child(q,"version");
        String rev = str(ver,"device_id")+":"+str(ver,"version")+":"+str(ver,"timestamp_ms");
        String qrev = str(qv,"device_id")+":"+str(qv,"version")+":"+str(qv,"timestamp_ms");
        boolean ownStatus=link.id.equals(str(ver,"device_id"));
        boolean ownQueue=link.id.equals(str(qv,"device_id"));
        if (ownStatus && ownQueue && owned!=null) return;
        boolean change=!id.equals(selected) || index!=idx;
        boolean changedQueue=!qrev.equals(queueRev) && !ownQueue;
        boolean changedStatus=!rev.equals(lastVersion) && !ownStatus;
        if(!change && !changedStatus && !changedQueue) return;
        lastVersion=rev;
        queueRev=qrev;
        queue=q;
        index=idx;
        if (change || changedStatus) {
            paused=Boolean.parseBoolean(str(status,"paused"));
            position=Math.max(0,number(status,"progress_ms",0));
            apply=true;
        }
        if (change || changedQueue) {
            pendingStart=change || owned==null;
            if (change && owned!=null && ctl.current==owned) ym.stop();
            if (change) owned=null;
            selected=id;
            pendingSid=sessionId(q);
            if (pendingSid.isEmpty() && "RADIO".equals(str(q,"entity_type"))) pendingSid="new";
            JsonElement seeds=session(q).get("seeds");
            pendingSeed=seeds!=null && seeds.isJsonArray() && seeds.getAsJsonArray().size()>0 ?
                    seeds.toString() : YandexMusicProvider.WAVE_SEED;
            pendingBatch=str(child(list.get(idx).getAsJsonObject(),"track_info"),"batch_id_optional");
            pendingFor=ctl.current;
            pending=ym.remoteTracks(window(q,idx));
        }
    }

    private static String trackId(JsonArray list, int i) {
        if (i < 0 || i >= list.size() || !list.get(i).isJsonObject()) return "";
        JsonObject item = list.get(i).getAsJsonObject();
        if (!"TRACK".equals(str(item,"playable_type")) && !str(item,"playable_type").isEmpty()) return "";
        String id = str(item,"playable_id").split(":",2)[0];
        return id.matches("[0-9]{1,20}") ? id : "";
    }

    private void buildQueue(List<Track> tracks,String sid,long now) {
        JsonArray items=new JsonArray();
        int at=0;
        if (queue!=null && queue.has("playable_list") && index>=0 && index<queue.getAsJsonArray("playable_list").size()) {
            JsonArray old=queue.getAsJsonArray("playable_list");
            int end=Math.min(old.size(),index+(trackId(old,index).equals(tracks.get(0).id())?0:1));
            for(int i=Math.max(0,end-10);i<end;i++) { items.add(old.get(i)); at++; }
        }
        for(Track t:tracks) {
            JsonObject item=obj("playable_id",t.id(),"playable_type","TRACK","title",t.title(),"from","music-main");
            if(t.coverUrl()!=null) item.addProperty("cover_url_optional",t.coverUrl());
            if (sid!=null) item.add("track_info",obj("track_source_key",0));
            items.add(item);
        }
        index=at;
        queue=obj("entity_type",sid==null?"VARIOUS":"RADIO","current_playable_index",index,
                "playable_list",items,"options",obj("repeat_mode","NONE"),"version",version(now),"from_optional","music-main");
        if(sid!=null && !sid.equals("new")) {
            JsonObject entity=obj("session_id",sid);
            if(sid.equals(pendingSid) && pendingSeed.startsWith("[")) entity.add("seeds",JsonParser.parseString(pendingSeed));
            JsonArray sources=new JsonArray();
            sources.add(obj("key",0,"wave_source",obj("source_type","ONLINE_BY_DEFAULT")));
            queue.add("queue",obj("wave_queue",obj("live_playable_index",index,"entity_options",
                    obj("wave_entity_optional",entity,"track_sources",sources))));
            queue.add("adding_options_optional",obj("radio_options",obj("session_id",sid)));
        }
    }

    private JsonObject version(long now) {
        return obj("deviceId",link.id,"version",Long.toString(ThreadLocalRandom.current().nextLong(1,1000000000000000000L)),
                "timestampMs",Long.toString(now));
    }

    private void report(boolean changed, long now) {
        lastReport = now;
        reportedPaused = !ym.isPlaying();
        long duration = Math.max(0,owned.durationMs());
        JsonObject status = obj("progressMs",Long.toString(Math.min(duration,Math.max(0,ym.positionMs()))),
                "durationMs",Long.toString(duration),"paused",reportedPaused,"playbackSpeed",1,"version",version(now));
        if (changed) {
            JsonObject q = queue.deepCopy();
            q.addProperty("current_playable_index",index);
            q.add("version",version(now));
            link.send(obj("updatePlayerState",obj("playerState",obj("playerQueue",q,"status",status))));
        } else link.send(obj("updatePlayingStatus",obj("playingStatus",status)));
    }
}
