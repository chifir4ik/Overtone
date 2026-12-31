package dev.musicplayer.provider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.config.TokenStore;
import dev.musicplayer.model.MusicEntity;
import dev.musicplayer.model.Page;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.Track;
import dev.musicplayer.net.SafeHttp;
import dev.musicplayer.util.Browser;
import dev.musicplayer.util.Json;
import dev.musicplayer.util.T;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Spotify as a remote control: the Web API cannot stream audio, so tracks play in the
 * user's own Spotify app (Spotify Connect) and this provider drives it and mirrors its state.
 */
public final class SpotifyProvider implements MusicProvider {
   public static final int PORT = 43821;
   public static final String REDIRECT = "http://127.0.0.1:43821/callback";
   private static final String API = "https://api.spotify.com/v1";
   private static final String ACCOUNTS = "https://accounts.spotify.com";
   private static final String SCOPES = "user-read-playback-state user-modify-playback-state user-library-read user-library-modify playlist-read-private playlist-read-collaborative";
   private static final Pattern CLIENT_ID = Pattern.compile("[0-9a-fA-F]{32}");
   private static final long LOGIN_TIMEOUT_MS = 180000L;
   private static final long END_WINDOW_MS = 3000L;
   /** Сколько ждём, пока приложение Spotify реально заиграет: на слабых компах оно просыпается секунды по 4-5. */
   private static final long SETTLE_MS = 7000L;
   private static final SafeHttp HTTP = new SafeHttp(Set.of("spotify.com"));
   private static final SecureRandom RANDOM = new SecureRandom();
   private static volatile ServerSocket pendingLogin;
   private final Set<String> likedIds = ConcurrentHashMap.newKeySet();
   private final AtomicInteger generation = new AtomicInteger();
   private volatile String clientId = TokenStore.get("spotifyClientId");
   private volatile String refreshToken = TokenStore.get("spotifyRefresh");
   private volatile String userName = orEmpty(TokenStore.get("spotifyName"));
   private volatile String accessToken;
   private volatile long accessExpires;
   private volatile String deviceId;
   private volatile String deviceName = "";
   private volatile boolean deviceActive;
   private volatile String userId = TokenStore.get("spotifyUserId");
   /**
    * Альбом каждого трека из поиска и списков. Раньше трек всегда запускался внутри своего альбома — из-за этого
    * Spotify после конца трека продолжал играть альбом вместо «Любимых». Теперь альбом — только запасной вариант,
    * если устройство не приняло трек иначе (см. startRemote).
    */
   private static final Map<String, String> ALBUMS = new ConcurrentHashMap<>();
   /** Откуда запускать следующий трек: контекст Spotify («Любимые», плейлист) или список треков очереди. */
   /** Особый контекст: «Любимые» пользователя (адрес вида spotify:user:ID:collection узнаётся при запуске). */
   public static final String LIKED = "liked";

   public record PlayContext(String contextUri, List<String> trackIds) {
      public static final PlayContext NONE = new PlayContext(null, List.of());
   }
   private volatile PlayContext nextContext = PlayContext.NONE;
   private volatile PlayContext startedContext = PlayContext.NONE;
   /** Трек уже перезапускали внутри альбома, потому что иначе устройство его не заиграло. */
   private volatile boolean albumRetried;
   /** Что Spotify играл при последнем опросе: если он сам уже перешёл на нужный трек, команду play не шлём. */
   private volatile String observedId = "";
   private volatile long observedProgress;
   private volatile long observedAt;
   private volatile boolean observedPlaying;
   /** Позиция трека, на которой его видели последний раз, пока он ещё был текущим: для конца трека с кроссфейдом. */
   private volatile long lastSeenPosition;
   /** Кроссфейд в Spotify бывает до 12 с: столько до конца трек может смениться сам. */
   private static final long CROSSFADE_WINDOW_MS = 15000L;
   private volatile Runnable finished;
   private volatile String playingId;
   private volatile long durationMs;
   private volatile long startedAt;
   private volatile boolean playing;
   private volatile long progressMs;
   private volatile long progressAt;
   private volatile float volume = -1.0F;
   private volatile int sentVolume = -1;
   private volatile boolean local;
   private volatile boolean confirmed;
   private volatile Track lastTrack;
   private volatile Consumer<String> errorSink;
   private Thread poller;

   @Override
   public Platform platform() {
      return Platform.SPOTIFY;
   }

   @Override
   public boolean isLoggedIn() {
      return this.refreshToken != null;
   }

   @Override
   public String accountName() {
      return this.isLoggedIn() ? this.userName : "";
   }

   @Override
   public Set<MusicEntity.Kind> searchKinds() {
      return Set.of(MusicEntity.Kind.PLAYLIST);
   }

   @Override
   public boolean hasMyPlaylists() {
      return this.isLoggedIn();
   }

   public String savedClientId() {
      return orEmpty(this.clientId);
   }

   @Override
   public void logout() {
      this.stop();
      this.refreshToken = null;
      this.accessToken = null;
      this.userName = "";
      this.deviceId = null;
      this.likedIds.clear();
      TokenStore.set("spotifyRefresh", null);
      TokenStore.set("spotifyName", null);
      TokenStore.set("spotifyUserId", null);
      this.userId = null;
   }

   public CompletableFuture<Void> login(String input) {
      String id = input == null ? "" : input.trim();
      if (!CLIENT_ID.matcher(id).matches()) {
         return CompletableFuture.failedFuture(new IOException(T.get("err.sp_bad_client")));
      } else {
         return Background.run(() -> {
            String verifier = randomToken(64);
            String state = randomToken(16);
            String challenge = Base64.getUrlEncoder()
               .withoutPadding()
               .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
            String code;
            try (ServerSocket server = this.listen()) {
               Browser.open(
                  ACCOUNTS
                     + "/authorize?response_type=code&client_id="
                     + id
                     + "&scope="
                     + enc(SCOPES)
                     + "&redirect_uri="
                     + enc(REDIRECT)
                     + "&code_challenge_method=S256&code_challenge="
                     + challenge
                     + "&state="
                     + state
               );
               code = awaitCode(server, state);
            }

            JsonObject tok = tokenRequest(
               "grant_type=authorization_code&code=" + enc(code) + "&redirect_uri=" + enc(REDIRECT) + "&client_id=" + id + "&code_verifier=" + verifier
            );
            this.clientId = id;
            TokenStore.set("spotifyClientId", id);
            this.acceptTokens(tok);
            JsonObject me = this.api("GET", "/me", null);
            String name = Json.str(me, "display_name");
            this.userName = name.isBlank() ? Json.str(me, "id") : name;
            TokenStore.set("spotifyName", this.userName);
            this.userId = Json.str(me, "id");
            TokenStore.set("spotifyUserId", this.userId);
            this.refreshLikes();
            return null;
         });
      }
   }

   private ServerSocket listen() throws IOException {
      ServerSocket old = pendingLogin;
      if (old != null) {
         old.close();
      }

      ServerSocket s = new ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"));
      s.setSoTimeout((int)LOGIN_TIMEOUT_MS);
      pendingLogin = s;
      return s;
   }

   private static String awaitCode(ServerSocket server, String state) throws IOException {
      long deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS;

      while (System.currentTimeMillis() < deadline) {
         try (Socket c = server.accept()) {
            c.setSoTimeout(5000);
            BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.US_ASCII));
            String line = in.readLine();

            String header;
            do {
               header = in.readLine();
            } while (header != null && !header.isEmpty());

            String[] parts = line == null ? new String[0] : line.split(" ");
            if (parts.length < 2 || !parts[1].startsWith("/callback")) {
               reply(c, 404, "");
            } else {
               Map<String, String> q = query(parts[1]);
               if (!state.equals(q.get("state"))) {
                  reply(c, 400, T.get("err.sp_denied"));
                  throw new IOException(T.get("err.sp_denied"));
               }

               if (q.containsKey("error") || !q.containsKey("code")) {
                  reply(c, 200, T.get("err.sp_denied"));
                  throw new IOException(T.get("err.sp_denied"));
               }

               reply(c, 200, T.get("login.sp_done"));
               return q.get("code");
            }
         } catch (SocketTimeoutException var11) {
            break;
         }
      }

      throw new IOException(T.get("err.sp_timeout"));
   }

   private static void reply(Socket c, int status, String text) throws IOException {
      String html = "<!doctype html><meta charset=utf-8><title>Overtone</title><body style=\"font:18px sans-serif;background:#121212;color:#fff;text-align:center;padding-top:20vh\">"
         + text.replace("<", "&lt;")
         + "</body>";
      byte[] body = html.getBytes(StandardCharsets.UTF_8);
      OutputStream out = c.getOutputStream();
      out.write(
         ("HTTP/1.1 " + status + " OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII)
      );
      out.write(body);
      out.flush();
   }

   private static Map<String, String> query(String path) {
      Map<String, String> out = new HashMap<>();
      int i = path.indexOf(63);
      if (i < 0) {
         return out;
      } else {
         for (String kv : path.substring(i + 1).split("&")) {
            int eq = kv.indexOf(61);
            if (eq > 0) {
               out.put(URLDecoder.decode(kv.substring(0, eq), StandardCharsets.UTF_8), URLDecoder.decode(kv.substring(eq + 1), StandardCharsets.UTF_8));
            }
         }

         return out;
      }
   }

   private static JsonObject tokenRequest(String form) throws Exception {
      SafeHttp.Reply r = HTTP.send("POST", ACCOUNTS + "/api/token", Map.of("Content-Type", "application/x-www-form-urlencoded"), form);
      JsonObject o = parse(r.body());
      if (r.status() / 100 != 2) {
         String why = Json.str(o, "error_description");
         throw new IOException("Spotify: " + (why.isEmpty() ? "HTTP " + r.status() : why));
      } else {
         return o;
      }
   }

   private void acceptTokens(JsonObject tok) {
      this.accessToken = Json.str(tok, "access_token");
      long ttl = tok.has("expires_in") ? tok.get("expires_in").getAsLong() : 3600L;
      this.accessExpires = System.currentTimeMillis() + (ttl - 60L) * 1000L;
      String refresh = Json.str(tok, "refresh_token");
      if (!refresh.isEmpty()) {
         this.refreshToken = refresh;
         TokenStore.set("spotifyRefresh", refresh);
      }
   }

   private synchronized String token(boolean force) throws Exception {
      String rt = this.refreshToken;
      if (rt == null) {
         throw new IOException(T.get("err.sp_relogin"));
      } else if (!force && this.accessToken != null && System.currentTimeMillis() < this.accessExpires) {
         return this.accessToken;
      } else {
         try {
            this.acceptTokens(tokenRequest("grant_type=refresh_token&refresh_token=" + enc(rt) + "&client_id=" + this.clientId));
         } catch (IOException var4) {
            MusicPlayerMod.LOGGER.warn("Spotify token refresh failed: {}", var4.getMessage());
            throw new IOException(T.get("err.sp_relogin"));
         }

         return this.accessToken;
      }
   }

   private JsonObject api(String method, String path, String json) throws Exception {
      for (int attempt = 0; ; attempt++) {
         Map<String, String> h = new HashMap<>();
         h.put("Authorization", "Bearer " + this.token(attempt > 0));
         h.put("Accept", "application/json");
         if (json != null) {
            h.put("Content-Type", "application/json");
         }

         SafeHttp.Reply r = HTTP.send(method, API + path, h, json);
         if (r.status() != 401 || attempt != 0) {
            if (r.status() / 100 == 2) {
               return parse(r.body());
            }

            JsonObject err = Json.obj(parse(r.body()), "error");
            String reason = Json.str(err, "reason");
            if ("NO_ACTIVE_DEVICE".equals(reason) || r.status() == 404 && path.startsWith("/me/player")) {
               this.deviceId = null;
               throw new IOException(T.get("err.sp_no_device"));
            }

            if ("PREMIUM_REQUIRED".equals(reason)) {
               throw new IOException(T.get("err.sp_premium"));
            }

            String m = Json.str(err, "message");
            throw new SpotifyProvider.HttpError(r.status(), "Spotify: " + (m.isEmpty() ? "HTTP " + r.status() : m));
         }
      }
   }

   private static JsonObject parse(String body) {
      try {
         JsonElement e = body == null || body.isBlank() ? null : JsonParser.parseString(body);
         return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
      } catch (Exception var2) {
         return new JsonObject();
      }
   }

   @Override
   public CompletableFuture<List<Track>> search(String q) {
      return Background.run(() -> {
         List<Track> out = new ArrayList<>();

         for (int offset = 0; offset < 30; offset += 10) {
            JsonObject r = this.api("GET", "/search?type=track&limit=10&offset=" + offset + "&q=" + enc(q), null);
            JsonArray items = Json.array(Json.obj(r, "tracks"), "items");
            addTracks(out, items, false);
            if (items.size() < 10) {
               break;
            }
         }

         return out;
      });
   }

   @Override
   public CompletableFuture<List<Track>> likedTracks() {
      return Background.run(() -> {
         List<Track> out = new ArrayList<>();

         for (int offset = 0; offset < 500; offset += 50) {
            JsonArray items = Json.array(this.api("GET", "/me/tracks?limit=50&offset=" + offset, null), "items");
            addTracks(out, items, true);
            if (items.size() < 50) {
               break;
            }
         }

         for (Track t : out) {
            this.likedIds.add(t.id());
         }

         return out;
      });
   }

   private void refreshLikes() {
      this.likedTracks().exceptionally(e -> {
         MusicPlayerMod.LOGGER.debug("Spotify likes unavailable: {}", e.getMessage());
         return List.of();
      });
   }

   /** Tracks and playlists for one query, for the Tracks / Playlists tabs. */
   public CompletableFuture<SpotifyProvider.SearchAll> searchAll(String q) {
      return Background.run(() -> {
         List<Track> tracks = new ArrayList<>();
         List<MusicEntity> playlists = new ArrayList<>();

         for (int offset = 0; offset < 30; offset += 10) {
            String types = offset < 20 ? "track,playlist" : "track";
            JsonObject r = this.api("GET", "/search?type=" + enc(types) + "&limit=10&offset=" + offset + "&q=" + enc(q), null);
            JsonArray items = Json.array(Json.obj(r, "tracks"), "items");
            addTracks(tracks, items, false);
            addPlaylists(playlists, Json.array(Json.obj(r, "playlists"), "items"));
            if (items.size() < 10) {
               break;
            }
         }

         return new SpotifyProvider.SearchAll(tracks, playlists);
      });
   }

   /** Opens "my playlists" (MusicEntity.MINE) or one playlist's tracks. */
   public CompletableFuture<Page> open(MusicEntity e) {
      return Background.run(() -> {
         if (e.isMine()) {
            List<MusicEntity> mine = new ArrayList<>();

            for (int offset = 0; offset < 300; offset += 50) {
               JsonArray items;
               try {
                  items = Json.array(this.api("GET", "/me/playlists?limit=50&offset=" + offset, null), "items");
               } catch (SpotifyProvider.HttpError var7) {
                  // logged in before playlists were supported: the token lacks the playlist scopes
                  throw var7.status != 401 && var7.status != 403 ? var7 : new IOException(T.get("err.sp_rescope"));
               }

               addPlaylists(mine, items);
               if (items.size() < 50) {
                  break;
               }
            }

            return new Page(e, List.of(), mine);
         } else {
            List<Track> tracks = new ArrayList<>();
            String base = "/playlists/" + enc(e.id()) + "/items";

            for (int offset = 0; offset < 1000; offset += 50) {
               JsonArray items;
               try {
                  items = Json.array(this.api("GET", base + "?limit=50&additional_types=track&offset=" + offset, null), "items");
               } catch (SpotifyProvider.HttpError var8) {
                  if (var8.status == 403) {
                     throw new IOException(T.get("err.sp_foreign_playlist"));
                  }

                  if (var8.status != 404 || !base.endsWith("/items")) {
                     throw var8;
                  }

                  // older API shape, before the 2026 rename
                  base = "/playlists/" + enc(e.id()) + "/tracks";
                  offset -= 50;
                  continue;
               }

               addTracks(tracks, items, true);
               if (items.size() < 50) {
                  break;
               }
            }

            return new Page(e, tracks, List.of());
         }
      });
   }

   private static void addPlaylists(List<MusicEntity> out, JsonArray items) {
      for (JsonElement e : items) {
         if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            String id = Json.str(o, "id");
            if (!id.isEmpty()) {
               JsonObject count = o.has("items") && o.get("items").isJsonObject() ? Json.obj(o, "items") : Json.obj(o, "tracks");
               String owner = Json.str(Json.obj(o, "owner"), "display_name");
               String total = Json.str(count, "total");
               String sub = owner + (total.isEmpty() ? "" : (owner.isEmpty() ? "" : " · ") + T.tracks(Integer.parseInt(total)));
               JsonArray images = Json.array(o, "images");
               String cover = imageUrl(images);
               out.add(new MusicEntity(MusicEntity.Kind.PLAYLIST, id, Json.str(o, "name"), sub, cover.isEmpty() ? null : cover));
            }
         }
      }
   }

   private static void addTracks(List<Track> out, JsonArray items, boolean wrapped) {
      for (JsonElement e : items) {
         if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            if (wrapped) {
               // playlist rows wrap the track in "item" (2026) or "track" (before)
               o = o.has("item") && o.get("item").isJsonObject() ? Json.obj(o, "item") : Json.obj(o, "track");
            }

            String type = Json.str(o, "type");
            String id = Json.str(o, "id");
            if (!id.isEmpty() && (type.isEmpty() || type.equals("track")) && !"true".equals(Json.str(o, "is_local"))) {
               out.add(parseTrack(o));
            }
         }
      }
   }

   private static Track parseTrack(JsonObject o) {
      List<String> artists = new ArrayList<>();

      for (JsonElement a : Json.array(o, "artists")) {
         if (a.isJsonObject()) {
            String n = Json.str(a.getAsJsonObject(), "name");
            if (!n.isEmpty()) {
               artists.add(n);
            }
         }
      }

      JsonObject album = Json.obj(o, "album");
      String albumUri = Json.str(album, "uri");
      if (!albumUri.isEmpty()) ALBUMS.put(Json.str(o, "id"), albumUri);
      JsonArray images = Json.array(album, "images");
      String cover = imageUrl(images);
      long duration = o.has("duration_ms") && !o.get("duration_ms").isJsonNull() ? o.get("duration_ms").getAsLong() : 0L;
      String albumName = Json.str(album, "name");
      return new Track(
         Json.str(o, "id"),
         Json.str(o, "name"),
         String.join(", ", artists),
         albumName.isEmpty() ? null : albumName,
         duration,
         cover.isEmpty() ? null : cover,
         Platform.SPOTIFY.id,
         null,
         String.join("\n", artists)
      );
   }

   @Override
   public boolean supportsLikes() {
      return this.isLoggedIn();
   }

   @Override
   public boolean isLiked(String trackId) {
      return this.likedIds.contains(trackId);
   }

   @Override
   public CompletableFuture<Void> setLiked(Track t, boolean like) {
      return Background.run(() -> {
         String method = like ? "PUT" : "DELETE";

         try {
            this.api(method, "/me/library?uris=" + enc("spotify:track:" + t.id()), null);
         } catch (SpotifyProvider.HttpError var5) {
            if (var5.status != 404 && var5.status != 410) {
               throw var5;
            }

            this.api(method, "/me/tracks?ids=" + t.id(), null);
         }

         if (like) {
            this.likedIds.add(t.id());
         } else {
            this.likedIds.remove(t.id());
         }

         return null;
      });
   }

   private String device() throws Exception {
      String id = this.deviceId;
      if (id != null) {
         return id;
      } else {
         // Раньше брался последний попавшийся «computer», а это бывает и закрытая вкладка веб-плеера, и чужой ПК:
         // трек уходил туда, Spotify замирал на нуле и сам переставал слушаться кнопок. Теперь сначала активное
         // устройство, потом приложение на этом компе (Spotify называет его именем компа), и только потом остальное.
         String host = hostName();
         String best = null, bestName = "";
         int bestScore = -1;
         for (JsonElement e : Json.array(this.api("GET", "/me/player/devices", null), "devices")) {
            JsonObject d = e.getAsJsonObject();
            String did = Json.str(d, "id");
            if ("true".equals(Json.str(d, "is_restricted")) || did.isEmpty()) continue;
            String name = Json.str(d, "name");
            boolean computer = "computer".equalsIgnoreCase(Json.str(d, "type"));
            int score = "true".equals(Json.str(d, "is_active")) ? 4
                    : computer && !host.isEmpty() && name.equalsIgnoreCase(host) ? 3
                    : computer && !name.toLowerCase(Locale.ROOT).contains("web player") ? 2
                    : 1;
            if (score > bestScore) {
               best = did;
               bestName = name;
               bestScore = score;
            }
         }

         if (best == null) throw new IOException(T.get("err.sp_no_device"));
         MusicPlayerMod.LOGGER.info("Spotify: playing on device \"{}\"", bestName);
         this.deviceId = best;
         this.deviceName = bestName;
         this.deviceActive = bestScore == 4;
         return best;
      }
   }

   private static String hostName() {
      String env = System.getenv("COMPUTERNAME");
      if (env != null && !env.isBlank()) return env.trim();
      try {
         return InetAddress.getLocalHost().getHostName();
      } catch (Exception e) {
         return "";
      }
   }

   private JsonObject player(String method, String path, String json) throws Exception {
      String sep = path.contains("?") ? "&" : "?";

      try {
         return this.api(method, "/me/player" + path + sep + "device_id=" + enc(this.device()), json);
      } catch (IOException var6) {
         if (this.deviceId != null) {
            throw var6;
         } else {
            return this.api(method, "/me/player" + path + sep + "device_id=" + enc(this.device()), json);
         }
      }
   }

   /** Контекст для следующего play(): ставит контроллер (откуда трек — «Любимые», плейлист или просто очередь). */
   public void setContext(PlayContext c) {
      this.nextContext = c == null ? PlayContext.NONE : c;
   }

   /** «Любимые» как контекст Spotify: тогда после конца трека приложение само продолжит «Любимые», а не альбом. */
   public String likedContextUri() {
      String id = this.userId;
      if (id == null || id.isEmpty()) {
         try {
            id = Json.str(this.api("GET", "/me", null), "id");
            if (!id.isEmpty()) {
               this.userId = id;
               TokenStore.set("spotifyUserId", id);
            }
         } catch (Exception e) {
            return null;
         }
      }
      return id == null || id.isEmpty() ? null : "spotify:user:" + id + ":collection";
   }

   private static String uri(String trackId) {
      return "spotify:track:" + trackId;
   }

   /**
    * Тело команды play. Порядок: контекст («Любимые» или плейлист) с нужного трека, затем список треков очереди
    * (Spotify сам продолжит её, если Overtone не успеет переключить), и только если устройство не приняло трек
    * ни так, ни так, — альбом трека, как раньше.
    */
   private String playBody(Track t, PlayContext ctx, boolean album) {
      String offset = ",\"offset\":{\"uri\":\"" + uri(t.id()) + "\"},\"position_ms\":0}";
      if (album) {
         String a = this.albumOf(t.id());
         if (!a.isEmpty()) return "{\"context_uri\":\"" + a + "\"" + offset;
      }
      String context = LIKED.equals(ctx.contextUri()) ? this.likedContextUri() : ctx.contextUri();
      if (!album && context != null) return "{\"context_uri\":\"" + context + "\"" + offset;
      StringBuilder uris = new StringBuilder("{\"uris\":[\"").append(uri(t.id())).append('"');
      int n = 0;
      for (String id : ctx.trackIds()) {
         if (id == null || id.equals(t.id())) continue;
         if (++n > 40) break;
         uris.append(",\"").append(uri(id)).append('"');
      }
      return uris.append("],\"position_ms\":0}").toString();
   }

   private void startRemote(Track t, PlayContext ctx, boolean album) throws Exception {
      // устройство выбираем заново: его могли сменить в самом Spotify или закрыть с тех пор
      this.deviceId = null;
      // Спящее приложение часто принимает команду и ничего не играет: сначала переводим воспроизведение на него
      if (!this.deviceActive) this.transfer(this.device());
      String body = this.playBody(t, ctx, album);
      try {
         this.sendPlay(body);
      } catch (HttpError e) {
         // контекст «Любимых» или чужой плейлист устройство может не принять: тогда список треков
         if (e.status / 100 == 4 && !album && ctx.contextUri() != null) {
            MusicPlayerMod.LOGGER.info("Spotify: context {} rejected (HTTP {}), playing the queue instead", ctx.contextUri(), e.status);
            this.sendPlay(this.playBody(t, new PlayContext(null, ctx.trackIds()), false));
         } else {
            throw e;
         }
      }
   }

   private void sendPlay(String body) throws Exception {
      try {
         this.player("PUT", "/play", body);
      } catch (HttpError e) {
         if (e.status / 100 != 5) throw e;
         // 502 = Spotify не достучался до приложения. Будим его ещё раз и повторяем
         MusicPlayerMod.LOGGER.info("Spotify: device \"{}\" did not answer (HTTP {}), retrying", this.deviceName, e.status);
         this.deviceId = null;
         this.transfer(this.device());
         try {
            this.player("PUT", "/play", body);
         } catch (HttpError again) {
            if (again.status / 100 != 5) throw again;
            this.deviceId = null;
            throw new IOException(T.get("err.sp_no_answer", this.deviceName));
         }
      }
   }

   private String albumOf(String trackId) {
      String uri = ALBUMS.get(trackId);
      if (uri != null) return uri;
      try {
         uri = Json.str(Json.obj(this.api("GET", "/tracks/" + enc(trackId), null), "album"), "uri");
      } catch (Exception e) {
         MusicPlayerMod.LOGGER.debug("Spotify album of {} unknown: {}", trackId, e.getMessage());
         return "";
      }
      if (!uri.isEmpty()) ALBUMS.put(trackId, uri);
      return uri;
   }

   private void transfer(String device) throws InterruptedException {
      try {
         this.api("PUT", "/me/player", "{\"device_ids\":[\"" + device + "\"],\"play\":false}");
         this.deviceActive = true;
         Thread.sleep(500L);
      } catch (InterruptedException e) {
         throw e;
      } catch (Exception e) {
         MusicPlayerMod.LOGGER.debug("Spotify transfer failed: {}", e.getMessage());
      }
   }

   /** Через приложение (D-Bus) или через Web API: на Linux по умолчанию приложение, см. настройку «Spotify на Linux». */
   private static boolean viaApp() {
      PlayerConfig.SpotifyControl c = PlayerConfig.get().spotifyControl;
      if (c == PlayerConfig.SpotifyControl.WEB_API) return false;
      return Mpris.available();
   }

   @Override
   public CompletableFuture<Void> play(Track t) {
      int my = this.generation.incrementAndGet();
      PlayContext ctx = this.nextContext;
      this.nextContext = PlayContext.NONE;
      // Spotify уже сам перешёл на этот трек (конец предыдущего в том же контексте): не перезапускаем его с нуля
      long now = System.currentTimeMillis();
      if (t.id().equals(this.observedId) && this.observedPlaying && now - this.observedAt < 3000L && this.observedProgress < 10000L) {
         this.lastTrack = t;
         this.durationMs = t.durationMs();
         this.progressMs = this.observedProgress + (now - this.observedAt);
         this.progressAt = now;
         this.startedAt = now - this.progressMs;
         this.lastSeenPosition = this.progressMs;
         this.confirmed = true;
         this.albumRetried = false;
         this.startedContext = ctx;
         this.playing = true;
         this.playingId = t.id();
         this.sentVolume = -1;
         this.ensurePoller();
         return CompletableFuture.completedFuture(null);
      }
      this.playingId = null;
      this.playing = false;
      this.lastTrack = t;
      return Background.run(() -> {
         // на Linux команда play из Web API вешала приложение, поэтому по умолчанию играем через него самого (MPRIS)
         this.local = viaApp();
         if (!this.local && Mpris.linux() && PlayerConfig.get().spotifyControl != PlayerConfig.SpotifyControl.WEB_API) {
            throw new IOException(T.get(Mpris.sandboxed() ? "err.sp_flatpak" : "err.sp_open_app"));
         }

         if (this.local) {
            Mpris.openUri(uri(t.id()));
         } else {
            this.startRemote(t, ctx, false);
         }

         if (this.generation.get() == my) {
            this.confirmed = false;
            this.albumRetried = false;
            this.startedContext = ctx;
            this.durationMs = t.durationMs();
            this.progressMs = 0L;
            this.progressAt = System.currentTimeMillis();
            this.startedAt = this.progressAt;
            this.lastSeenPosition = 0L;
            this.playing = true;
            this.playingId = t.id();
            this.sentVolume = -1;
            this.ensurePoller();
         }

         if (this.local) {
            // через секунду после открытия трека Spotify прыгает на место, где его бросили: возвращаем на начало.
            // Считается только позиция дальше, чем реально прошло времени, иначе перезапустился бы честно начатый трек.
            long opened = System.currentTimeMillis();
            for (int i = 0; i < 30 && this.generation.get() == my; i++) {
               Thread.sleep(100L);
               Mpris.State st = Mpris.state();
               if (st != null && t.id().equals(st.trackId()) && st.positionMs() > System.currentTimeMillis() - opened + 1500L) {
                  Mpris.setPosition(t.id(), 0L);
                  this.progressMs = 0L;
                  this.progressAt = System.currentTimeMillis();
                  break;
               }
            }
         }

         return null;
      });
   }

   @Override
   public void stop() {
      this.generation.incrementAndGet();
      boolean was = this.playingId != null && this.playing;
      this.playingId = null;
      this.playing = false;
      if (was) {
         this.control("PUT", "/pause", Mpris::pause);
      }
   }

   @Override
   public void pause() {
      if (this.playingId != null) {
         this.progressMs = this.positionMs();
         this.progressAt = System.currentTimeMillis();
         this.playing = false;
         this.control("PUT", "/pause", Mpris::pause);
      }
   }

   @Override
   public void resume() {
      if (this.playingId != null) {
         this.progressAt = System.currentTimeMillis();
         this.playing = true;
         this.control("PUT", "/play", Mpris::play);
      } else if (this.lastTrack != null) {
         // трек потерян (Spotify переключили из приложения): запускаем заново, а не молчим
         this.play(this.lastTrack);
      }
   }

   @Override
   public void seek(long ms) {
      if (this.playingId != null) {
         this.progressMs = ms;
         this.progressAt = System.currentTimeMillis();
         String id = this.playingId;
         this.control("PUT", "/seek?position_ms=" + ms, () -> Mpris.setPosition(id, ms));
      }
   }

   private void control(String method, String path, Mpris.Call viaApp) {
      Background.run(() -> {
         if (this.local) {
            viaApp.run();
            return null;
         }

         return this.player(method, path, null);
      }).exceptionally(e -> {
         MusicPlayerMod.LOGGER.warn("Spotify {} failed: {}", path, e.getMessage());
         return null;
      });
   }

   @Override
   public long positionMs() {
      if (this.playingId == null) {
         return 0L;
      } else {
         long p = this.progressMs + (this.playing ? System.currentTimeMillis() - this.progressAt : 0L);
         return this.durationMs > 0L ? Math.min(p, this.durationMs) : p;
      }
   }

   @Override
   public boolean isPlaying() {
      return this.playingId != null && this.playing;
   }

   @Override
   public void setVolume(float v) {
      this.volume = v;
   }

   @Override
   public void onFinished(Runnable r) {
      this.finished = r;
   }

   @Override
   public void onAudioError(Consumer<String> sink) {
      this.errorSink = sink;
   }

   private synchronized void ensurePoller() {
      if (this.poller == null || !this.poller.isAlive()) {
         this.poller = new Thread(this::pollLoop, "musicplayer-spotify");
         this.poller.setDaemon(true);
         this.poller.start();
      }
   }

   private void pollLoop() {
      while (true) {
         long sleep = 1000L;

         try {
            if (this.playingId != null && this.isLoggedIn()) {
               this.pushVolume();
               this.poll();
               long left = this.durationMs - this.positionMs();
               if (this.playing && left < 2500L) {
                  sleep = 400L;
               }
            }
         } catch (Exception var5) {
            MusicPlayerMod.LOGGER.debug("Spotify poll failed: {}", var5.getMessage());
            sleep = 3000L;
         }

         try {
            Thread.sleep(sleep);
         } catch (InterruptedException var4) {
            return;
         }
      }
   }

   private void pushVolume() {
      float v = this.volume;
      int pct = spotifyPercent(v);
      if (v >= 0.0F && pct != this.sentVolume) {
         this.sentVolume = pct;

         try {
            if (this.local) {
               Mpris.setVolume(pct / 100.0);
            } else {
               this.player("PUT", "/volume?volume_percent=" + pct, null);
            }
         } catch (Exception var4) {
            MusicPlayerMod.LOGGER.debug("Spotify volume not applied: {}", var4.getMessage());
         }
      }
   }

   /** Громкость плеера мода линейная, а у Spotify она кубическая (громкость потока PipeWire): кубический корень уравнивает их. */
   static int spotifyPercent(float v) {
      float c = Math.max(0.0F, Math.min(1.0F, v));
      return c <= 0.0F ? 0 : Math.max(1, Math.round((float)Math.cbrt(c) * 100.0F));
   }

   private void poll() throws Exception {
      int gen = this.generation.get();
      String id = this.playingId;
      boolean present;
      String itemId;
      boolean isPlaying;
      long progress;
      if (this.local) {
         Mpris.State st = Mpris.state();
         present = st != null;
         itemId = present ? st.trackId() : "";
         isPlaying = present && st.playing();
         progress = present ? st.positionMs() : 0L;
         // региональная копия трека приходит с другим id, но с тем же названием
         if (present && id != null && !itemId.equals(id) && this.lastTrack != null && !st.title().isEmpty()
               && st.title().equalsIgnoreCase(this.lastTrack.title()) && progress < this.durationMs) {
            itemId = id;
         }
      } else {
         JsonObject s = this.api("GET", "/me/player?market=from_token", null);
         present = s.size() != 0;
         JsonObject item = Json.obj(s, "item");
         itemId = Json.str(item, "id");
         // Если трек недоступен в стране аккаунта, Spotify подменяет его региональной копией с другим id.
         // Раньше это считалось «не заиграло», и через 3 секунды вылетала ошибка, хотя музыка шла.
         if (id != null && !itemId.equals(id)
               && (id.equals(Json.str(Json.obj(item, "linked_from"), "id")) || sameSong(item))) {
            itemId = id;
         }
         isPlaying = "true".equals(Json.str(s, "is_playing"));
         progress = s.has("progress_ms") && !s.get("progress_ms").isJsonNull() ? s.get("progress_ms").getAsLong() : 0L;
      }
      long now = System.currentTimeMillis();
      this.observedId = present ? itemId : "";
      this.observedProgress = progress;
      this.observedAt = now;
      this.observedPlaying = isPlaying;

      if (id != null && gen == this.generation.get() && id.equals(this.playingId)) {
         boolean settling = now - this.startedAt < SETTLE_MS;
         boolean nearEnd = this.durationMs > 0L && this.positionMs() >= this.durationMs - END_WINDOW_MS;
         if (present && itemId.equals(id) && isPlaying) {
            this.confirmed = true;
         }

         if (present && itemId.equals(id)) {
            boolean wrapped = progress + 1000L < this.progressMs;
            boolean stoppedAtEnd = !isPlaying && (progress == 0L || this.durationMs > 0L && progress >= this.durationMs - 1000L);
            if (nearEnd && !settling && (wrapped || stoppedAtEnd)) {
               this.finish(gen);
            } else if (!this.confirmed && !settling && !isPlaying) {
               // трек принят, но устройство так и не заиграло (стоит на нуле)
               this.notStarted(gen, id, present, itemId, isPlaying);
            } else {
               this.progressMs = progress;
               this.progressAt = now;
               this.playing = isPlaying;
               if (this.confirmed) this.lastSeenPosition = progress;
            }
         } else if (!settling) {
            // Трек сменился сам. С кроссфейдом это случается за несколько секунд до конца, поэтому смотрим
            // не только на «последние 3 секунды», а на то, где трек видели в последний раз.
            long left = this.durationMs - Math.max(this.lastSeenPosition, Math.min(this.positionMs(), this.durationMs));
            // запасной признак по часам: у некоторых сборок Spotify позиция по D-Bus стоит на нуле
            long elapsed = now - this.startedAt;
            boolean byClock = this.durationMs > 0L && elapsed >= this.durationMs - CROSSFADE_WINDOW_MS && elapsed <= this.durationMs + 30000L;
            boolean endedByItself = nearEnd || this.confirmed && this.durationMs > 0L && (left <= CROSSFADE_WINDOW_MS || byClock);
            if (endedByItself) {
               this.finish(gen);
            } else if (!this.confirmed) {
               this.notStarted(gen, id, present, itemId, isPlaying);
            } else {
               // трек переключили в самом приложении Spotify: дальше им управляет оно
               this.playingId = null;
               this.playing = false;
            }
         }
      }
   }

   /** Устройство не заиграло трек: один раз пробуем внутри альбома (так его принимают капризные клиенты), потом говорим об ошибке. */
   private void notStarted(int gen, String id, boolean present, String itemId, boolean isPlaying) {
      Track t = this.lastTrack;
      if (!this.local && !this.albumRetried && t != null && t.id().equals(id)) {
         this.albumRetried = true;
         MusicPlayerMod.LOGGER.info("Spotify: \"{}\" did not start {}, retrying inside its album", this.deviceName, id);
         try {
            this.startRemote(t, this.startedContext, true);
            if (this.generation.get() == gen) {
               this.startedAt = System.currentTimeMillis();
               this.progressMs = 0L;
               this.progressAt = this.startedAt;
            }
            return;
         } catch (Exception e) {
            MusicPlayerMod.LOGGER.debug("Spotify album retry failed: {}", e.getMessage());
         }
      }
      this.playingId = null;
      this.playing = false;
      this.deviceId = null;
      MusicPlayerMod.LOGGER.info("Spotify: asked for {} on \"{}\", player reports {}",
            id, this.deviceName, present ? "track " + itemId + (isPlaying ? " playing" : " paused") : "nothing");
      Consumer<String> sink = this.errorSink;
      if (sink != null) sink.accept(T.get(present && itemId.equals(id) ? "err.sp_stuck" : "err.sp_not_started", this.deviceName));
   }

   private boolean sameSong(JsonObject item) {
      Track t = this.lastTrack;
      if (t == null || item.size() == 0) return false;
      long d = item.has("duration_ms") && item.get("duration_ms").isJsonPrimitive() ? item.get("duration_ms").getAsLong() : -1L;
      return Json.str(item, "name").equalsIgnoreCase(t.title()) && Math.abs(d - t.durationMs()) < 3000L;
   }

   private void finish(int gen) {
      if (this.generation.compareAndSet(gen, gen + 1)) {
         this.playingId = null;
         this.playing = false;
         Runnable r = this.finished;
         if (r != null) {
            r.run();
         }
      }
   }

   // --- Smart Shuffle ---

   /** Рекомендации Spotify отключены для новых приложений (с конца 2024): если сервер их не отдаёт, больше не спрашиваем. */
   private volatile boolean nativeRecoDead;
   /** Кандидаты по артисту Deezer: связанные артисты и их популярные треки. */
   private final Map<String, List<JsonObject>> smartPool = new ConcurrentHashMap<>();
   private static final java.util.Random RNG = new java.util.Random();

   /**
    * Похожий трек для Smart Shuffle: сначала рекомендации самого Spotify (у старых приложений они ещё работают), потом
    * связанные артисты из открытого API Deezer — их популярные треки ищутся обратно в Spotify. exclude — то, что уже
    * есть в очереди или недавно играло: такое не предлагаем, как и треки из «Любимых».
    */
   public CompletableFuture<Track> recommend(Track seed, Set<String> exclude) {
      return Background.run(() -> {
         Set<String> skip = new java.util.HashSet<>(exclude);
         skip.addAll(this.likedIds);
         skip.add(seed.id());
         Track t = this.nativeRecommendation(seed, skip);
         if (t == null) t = this.viaDeezer(seed, skip);
         if (t == null) throw new IOException(T.get("err.smart_nothing"));
         return t;
      });
   }

   private Track nativeRecommendation(Track seed, Set<String> skip) {
      if (this.nativeRecoDead) return null;
      try {
         JsonObject r = this.api("GET", "/recommendations?limit=20&seed_tracks=" + enc(seed.id()), null);
         List<Track> list = new ArrayList<>();
         addTracks(list, Json.array(r, "tracks"), false);
         java.util.Collections.shuffle(list, RNG);
         for (Track t : list) if (!skip.contains(t.id())) return t;
         return null;
      } catch (HttpError e) {
         if (e.status == 403 || e.status == 404 || e.status == 410) {
            this.nativeRecoDead = true;
            MusicPlayerMod.LOGGER.info("Spotify recommendations unavailable for this app (HTTP {}), using related artists", e.status);
         }
         return null;
      } catch (Exception e) {
         return null;
      }
   }

   private Track viaDeezer(Track seed, Set<String> skip) throws Exception {
      String artist = YouTubeMusicProvider.firstArtist(seed.artist());
      JsonObject found = DeezerApi.find(artist, seed.title());
      if (found == null) return null;
      String artistId = Json.str(Json.obj(found, "artist"), "id");
      if (artistId.isEmpty()) return null;
      List<JsonObject> pool = new ArrayList<>(this.candidates(artistId));
      java.util.Collections.shuffle(pool, RNG);
      Set<String> skipNames = new java.util.HashSet<>();
      skipNames.add(YouTubeMusicProvider.norm(seed.title()));
      int tries = 0;
      for (JsonObject c : pool) {
         if (++tries > 8) break;
         String title = Json.str(c, "title");
         String by = Json.str(Json.obj(c, "artist"), "name");
         if (title.isEmpty() || !skipNames.add(YouTubeMusicProvider.norm(title))) continue;
         Track t = this.findOnSpotify(title, by, skip);
         if (t != null) return t;
      }
      return null;
   }

   private List<JsonObject> candidates(String deezerArtistId) throws Exception {
      List<JsonObject> cached = this.smartPool.get(deezerArtistId);
      if (cached != null) return cached;
      List<JsonObject> out = new ArrayList<>();
      List<String> related = new ArrayList<>();
      for (JsonElement e : Json.array(DeezerApi.get("/artist/" + deezerArtistId + "/related?limit=15"), "data")) {
         if (e.isJsonObject() && !Json.str(e.getAsJsonObject(), "id").isEmpty()) related.add(Json.str(e.getAsJsonObject(), "id"));
      }
      java.util.Collections.shuffle(related, RNG);
      for (String id : related.subList(0, Math.min(5, related.size()))) {
         for (JsonElement e : Json.array(DeezerApi.get("/artist/" + id + "/top?limit=8"), "data")) if (e.isJsonObject()) out.add(e.getAsJsonObject());
      }
      // немного и того же исполнителя: так звучит Smart Shuffle и в самом Spotify
      List<JsonObject> own = new ArrayList<>();
      for (JsonElement e : Json.array(DeezerApi.get("/artist/" + deezerArtistId + "/top?limit=10"), "data")) if (e.isJsonObject()) own.add(e.getAsJsonObject());
      java.util.Collections.shuffle(own, RNG);
      out.addAll(own.subList(0, Math.min(3, own.size())));
      if (this.smartPool.size() > 60) this.smartPool.clear();
      this.smartPool.put(deezerArtistId, out);
      return out;
   }

   private Track findOnSpotify(String title, String artist, Set<String> skip) throws Exception {
      String q = "track:\"" + title.replace("\"", "") + "\" artist:\"" + artist.replace("\"", "") + "\"";
      JsonObject r = this.api("GET", "/search?type=track&limit=5&q=" + enc(q), null);
      List<Track> list = new ArrayList<>();
      addTracks(list, Json.array(Json.obj(r, "tracks"), "items"), false);
      String nt = YouTubeMusicProvider.norm(title), na = YouTubeMusicProvider.norm(artist);
      for (Track t : list) {
         if (skip.contains(t.id())) continue;
         String tt = YouTubeMusicProvider.norm(t.title()), ta = YouTubeMusicProvider.norm(t.artist());
         boolean titleOk = tt.equals(nt) || !nt.isEmpty() && (tt.startsWith(nt) || nt.startsWith(tt));
         boolean artistOk = na.isEmpty() || ta.contains(na) || na.contains(ta);
         if (titleOk && artistOk) return t;
      }
      return null;
   }

   private static String randomToken(int bytes) {
      byte[] b = new byte[bytes];
      RANDOM.nextBytes(b);
      return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
   }

   /** Spotify отдаёт картинки от большой к маленькой (640, 300, 64): для обложки 256 px хватает второй. */
   private static String imageUrl(JsonArray images) {
      int i = Math.min(1, images.size() - 1);
      return i >= 0 && images.get(i).isJsonObject() ? Json.str(images.get(i).getAsJsonObject(), "url") : "";
   }

   private static String orEmpty(String s) {
      return s == null ? "" : s;
   }

   private static String enc(String s) {
      return URLEncoder.encode(s, StandardCharsets.UTF_8);
   }

   public record SearchAll(List<Track> tracks, List<MusicEntity> playlists) {
   }

   static final class HttpError extends IOException {
      final int status;

      HttpError(int status, String message) {
         super(message);
         this.status = status;
      }
   }
}
