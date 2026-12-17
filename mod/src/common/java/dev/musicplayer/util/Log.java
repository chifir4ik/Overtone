package dev.musicplayer.util;

import org.slf4j.Logger;
import org.slf4j.helpers.FormattingTuple;
import org.slf4j.helpers.MessageFormatter;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.regex.Pattern;

/**
 * Лог мода: пишет в обычный лог игры и держит последние строки в памяти, чтобы их можно было скопировать
 * из настроек одной кнопкой. Debug-строки в лог игры не идут, но в буфер попадают — для диагностики.
 * Перед записью в буфер вырезаются параметры ссылок, токены и cookie: в ссылках googlevideo, например, есть IP.
 */
public final class Log {
    private static final int MAX_LINES = 600;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static final Pattern URL_QUERY = Pattern.compile("(https?://[^\\s?#\"']+)[?#][^\\s\"']*");
    private static final Pattern SECRET = Pattern.compile(
            "(?i)\\b(\\w*token|cookie|authorization|sapisid\\w*|secret|password|code_verifier|client_secret)(\"?\\s*[=:]\\s*\"?)[^\\s,;\"'}&]+");
    private static final Pattern AUTH = Pattern.compile("(?i)\\b(Bearer|SAPISIDHASH|OAuth)\\s+[^\\s,;\"']+");
    private static final Pattern COOKIE = Pattern.compile("(?i)\\bcookie(\"?\\s*[=:]\\s*)[^\\n\"]+");

    private final Logger out;

    public Log(Logger out) { this.out = out; }

    public void debug(String fmt, Object... args) { add('D', fmt, args); if (out.isDebugEnabled()) out.debug(fmt, args); }
    public void info(String fmt, Object... args)  { add('I', fmt, args); out.info(fmt, args); }
    public void warn(String fmt, Object... args)  { add('W', fmt, args); out.warn(fmt, args); }
    public void error(String fmt, Object... args) { add('E', fmt, args); out.error(fmt, args); }

    private static void add(char level, String fmt, Object[] args) {
        try {
            FormattingTuple t = MessageFormatter.arrayFormat(fmt, args);
            StringBuilder sb = new StringBuilder(LocalTime.now().format(TIME)).append(' ').append(level)
                    .append(" [").append(Thread.currentThread().getName()).append("] ").append(t.getMessage());
            if (t.getThrowable() != null) appendTrace(sb, t.getThrowable());
            String line = scrub(sb.toString());
            synchronized (LINES) {
                LINES.addLast(line);
                while (LINES.size() > MAX_LINES) LINES.removeFirst();
            }
        } catch (RuntimeException ignored) {
            // лог не должен ронять мод
        }
    }

    /** Короткий стек: тип, сообщение и несколько кадров каждой причины. */
    private static void appendTrace(StringBuilder sb, Throwable e) {
        int depth = 0;
        for (Throwable c = e; c != null && depth < 5; c = c.getCause(), depth++) {
            sb.append(depth == 0 ? "\n    " : "\n    caused by ").append(c);
            StackTraceElement[] st = c.getStackTrace();
            for (int i = 0; i < Math.min(st.length, depth == 0 ? 8 : 4); i++) sb.append("\n      at ").append(st[i]);
            if (c.getCause() == c) break;
        }
    }

    static String scrub(String s) {
        s = URL_QUERY.matcher(s).replaceAll("$1?…");
        s = AUTH.matcher(s).replaceAll("$1 ***");
        s = COOKIE.matcher(s).replaceAll("cookie$1***");
        return SECRET.matcher(s).replaceAll("$1$2***");
    }

    public static void clear() { synchronized (LINES) { LINES.clear(); } }

    public static int size() { synchronized (LINES) { return LINES.size(); } }

    /** Шапка с окружением и последние строки лога. */
    public static String dump(String header) {
        StringBuilder sb = new StringBuilder(header);
        if (!header.endsWith("\n")) sb.append('\n');
        sb.append("----- log (last ").append(MAX_LINES).append(" lines) -----\n");
        synchronized (LINES) {
            for (String l : LINES) sb.append(l).append('\n');
        }
        return sb.toString();
    }
}
