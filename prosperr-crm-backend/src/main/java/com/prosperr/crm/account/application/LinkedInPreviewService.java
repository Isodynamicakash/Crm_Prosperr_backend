package com.prosperr.crm.account.application;

import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Link preview for a LinkedIn URL, like the card WhatsApp shows: title, description and picture from the page's
 * public preview tags. It is one request per link (cached for a day), only ever to linkedin.com, and nothing is stored.
 * LinkedIn sometimes refuses these requests; then the page shows the details the BDR uploaded instead.
 */
@Service
public class LinkedInPreviewService {
    private static final Pattern ALLOWED = Pattern.compile("^https://(www\\.)?linkedin\\.com/(in|company|school|showcase)/[^/?#\\s]+/?$", Pattern.CASE_INSENSITIVE);
    private static final Duration TTL = Duration.ofHours(24);
    private static final Duration FAIL_TTL = Duration.ofMinutes(30);

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER)   // never follow a redirect off linkedin.com
            .build();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(Map<String, Object> value, Instant until) {}

    public Map<String, Object> preview(String rawUrl) {
        String url = normalise(rawUrl);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", url);
        if (url == null) { out.put("ok", false); out.put("reason", "Not a LinkedIn profile or company link"); return out; }
        Cached c = cache.get(url);
        if (c != null && c.until().isAfter(Instant.now())) return c.value();
        Map<String, Object> v = fetch(url);
        if (cache.size() > 2000) cache.clear();
        cache.put(url, new Cached(v, Instant.now().plus(Boolean.TRUE.equals(v.get("ok")) ? TTL : FAIL_TTL)));
        return v;
    }

    private Map<String, Object> fetch(String url) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", url);
        try {
            String target = url;
            for (int hop = 0; hop < 3; hop++) {
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(target))
                        .timeout(Duration.ofSeconds(6))
                        .header("User-Agent", "WhatsApp/2.23.20.0")
                        .header("Accept", "text/html")
                        .header("Accept-Language", "en")
                        .GET().build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() / 100 == 3) {
                    String loc = r.headers().firstValue("location").orElse("");
                    URI next = URI.create(target).resolve(loc);
                    if (next.getHost() == null || !next.getHost().toLowerCase().endsWith("linkedin.com") || !"https".equals(next.getScheme())) break;
                    if (next.getPath() != null && next.getPath().contains("authwall")) break;
                    target = next.toString();
                    continue;
                }
                if (r.statusCode() == 404) { out.put("ok", false); out.put("reason", "LinkedIn says this page doesn't exist"); out.put("notFound", true); return out; }
                if (r.statusCode() != 200) break;
                String body = r.body();
                String title = meta(body, "og:title");
                if (title == null) break;
                out.put("ok", true);
                out.put("title", title);
                out.put("description", meta(body, "og:description"));
                String img = meta(body, "og:image");
                out.put("image", img != null && img.startsWith("https://") ? img : null);
                return out;
            }
        } catch (Exception ignored) { /* LinkedIn unreachable or slow: no preview */ }
        out.put("ok", false);
        out.put("reason", "LinkedIn didn't share a preview for this link");
        return out;
    }

    private static String normalise(String raw) {
        if (raw == null) return null;
        String u = raw.trim().replaceFirst("^(?i)http://", "https://");
        if (!u.toLowerCase().startsWith("https://")) u = "https://" + u;
        u = u.replaceFirst("(?i)^https://linkedin\\.com", "https://www.linkedin.com");
        int q = u.indexOf('?'); if (q > 0) u = u.substring(0, q);
        Matcher m = Pattern.compile("^(https://www\\.linkedin\\.com/(?:in|company|school|showcase)/[^/?#\\s]+)", Pattern.CASE_INSENSITIVE).matcher(u);
        if (!m.find()) return null;
        String clean = m.group(1) + "/";
        return ALLOWED.matcher(clean).matches() ? clean : null;
    }

    private static String meta(String html, String property) {
        Matcher m = Pattern.compile("<meta[^>]+(?:property|name)=\"" + Pattern.quote(property) + "\"[^>]*content=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(html);
        if (!m.find()) {
            m = Pattern.compile("<meta[^>]+content=\"([^\"]*)\"[^>]*(?:property|name)=\"" + Pattern.quote(property) + "\"", Pattern.CASE_INSENSITIVE).matcher(html);
            if (!m.find()) return null;
        }
        String v = m.group(1).replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").trim();
        return v.isEmpty() ? null : (v.length() > 400 ? v.substring(0, 400) + "…" : v);
    }
}