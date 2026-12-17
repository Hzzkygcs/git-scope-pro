package review;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.intellij.util.io.HttpRequests;
import com.intellij.util.io.RequestBuilder;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Bitbucket Cloud REST API 2.0. */
public final class BitbucketCloudHost implements PrHost {

    private static final Logger LOG = system.Defs.getLogger(BitbucketCloudHost.class);
    private static final String API = "https://api.bitbucket.org/2.0/";
    private static final int MAX_PAGES = 100;

    /** No usable token: the user has to enter one. */
    public static final class AuthException extends IOException {
        AuthException(String message) {
            super(message);
        }
    }

    @Override
    public @NotNull PullRequest loadPullRequest(@NotNull PrLink link) throws IOException {
        return parsePullRequest(link, call(HttpRequests.request(api(link)), null));
    }

    @Override
    public @NotNull String fullHash(@NotNull String fullName, @NotNull String hash) throws IOException {
        JsonObject commit = call(HttpRequests.request(API + "repositories/" + fullName + "/commit/" + hash), null);
        return requireHash(string(commit, "hash"));
    }

    @Override
    public @NotNull List<PrThread> loadThreads(@NotNull PrLink link) throws IOException {
        List<JsonObject> comments = new ArrayList<>();
        String next = api(link) + "/comments?pagelen=100";
        for (int page = 0; next != null; page++) {
            // The token goes along with every request, so never follow a page link elsewhere.
            if (!next.startsWith(API)) throw new IOException("Unexpected page link from Bitbucket");
            if (page == MAX_PAGES) throw new IOException("Too many comments in this pull request");
            JsonObject response = call(HttpRequests.request(next), null);
            JsonArray values = response.getAsJsonArray("values");
            if (values != null) values.forEach(value -> comments.add(value.getAsJsonObject()));
            next = string(response, "next");
        }
        return parseThreads(comments);
    }

    @Override
    public void addComment(@NotNull PrLink link, @Nullable PrThread.Anchor anchor, @NotNull String text)
            throws IOException {
        postComment(link, commentBody(text, anchor, null));
    }

    @Override
    public void reply(@NotNull PrLink link, long threadId, @NotNull String text) throws IOException {
        postComment(link, commentBody(text, null, threadId));
    }

    @Override
    public void setResolved(@NotNull PrLink link, long threadId, boolean resolved) throws IOException {
        String url = api(link) + "/comments/" + threadId + "/resolve";
        call(resolved ? HttpRequests.post(url, null) : HttpRequests.delete(url), resolved ? "" : null);
    }

    private void postComment(PrLink link, JsonObject body) throws IOException {
        call(HttpRequests.post(api(link) + "/comments", HttpRequests.JSON_CONTENT_TYPE), body.toString());
    }

    static @NotNull JsonObject commentBody(@NotNull String text, @Nullable PrThread.Anchor anchor,
                                           @Nullable Long parentId) {
        JsonObject content = new JsonObject();
        content.addProperty("raw", text);
        JsonObject body = new JsonObject();
        body.add("content", content);
        if (anchor != null) {
            JsonObject inline = new JsonObject();
            inline.addProperty("path", anchor.path());
            if (anchor.newLine() != null) inline.addProperty("to", anchor.newLine());
            else if (anchor.oldLine() != null) inline.addProperty("from", anchor.oldLine());
            body.add("inline", inline);
        }
        if (parentId != null) {
            JsonObject parent = new JsonObject();
            parent.addProperty("id", parentId);
            body.add("parent", parent);
        }
        return body;
    }

    static @NotNull PullRequest parsePullRequest(@NotNull PrLink link, @NotNull JsonObject json) throws IOException {
        JsonObject source = object(json, "source");
        String sourceBranch = string(object(source, "branch"), "name");
        JsonObject target = object(json, "destination");
        String targetBranch = string(object(target, "branch"), "name");
        String mergeHash = string(object(json, "merge_commit"), "hash");
        if (sourceBranch == null || targetBranch == null) {
            throw new IOException("Bitbucket did not report the branches of this pull request");
        }
        return new PullRequest(link, orElse(string(json, "title"), ""), orElse(string(json, "state"), ""),
                string(object(source, "repository"), "full_name"), sourceBranch, targetBranch,
                requireHash(string(object(source, "commit"), "hash")),
                requireHash(string(object(target, "commit"), "hash")),
                mergeHash == null ? null : requireHash(mergeHash));
    }

    /** Hashes end up on git command lines, so nothing else may pass for one. */
    private static String requireHash(@Nullable String hash) throws IOException {
        if (hash == null || !hash.matches("[0-9a-f]{7,64}")) {
            throw new IOException("Bitbucket did not report the commits of this pull request");
        }
        return hash;
    }

    /** Groups comments into threads, in the order they were started. Threads without any text left are dropped. */
    static @NotNull List<PrThread> parseThreads(@NotNull List<JsonObject> comments) {
        Map<Long, JsonObject> byId = new LinkedHashMap<>();
        for (JsonObject comment : comments) byId.put(comment.get("id").getAsLong(), comment);

        Map<Long, List<PrComment>> replies = new HashMap<>();
        Map<Long, JsonObject> roots = new LinkedHashMap<>();
        for (JsonObject comment : byId.values()) {
            JsonObject root = comment;
            // Bounded, so a parent cycle in a broken response cannot hang the loop.
            for (int depth = 0; depth < byId.size(); depth++) {
                JsonObject parent = object(root, "parent");
                JsonObject known = parent == null ? null : byId.get(parent.get("id").getAsLong());
                if (known == null) break;
                root = known;
            }
            long rootId = root.get("id").getAsLong();
            roots.put(rootId, root);
            if (bool(comment, "deleted")) continue;
            replies.computeIfAbsent(rootId, id -> new ArrayList<>()).add(parseComment(comment));
        }

        List<PrThread> threads = new ArrayList<>();
        roots.forEach((id, root) -> {
            List<PrComment> texts = replies.get(id);
            if (texts != null) {
                texts.sort(java.util.Comparator.comparing(PrComment::createdOn).thenComparing(PrComment::id));
                threads.add(new PrThread(id, parseAnchor(root), object(root, "resolution") != null, List.copyOf(texts)));
            }
        });
        threads.sort(java.util.Comparator.comparing(PrThread::id));
        return threads;
    }

    private static PrComment parseComment(JsonObject comment) {
        String author = orElse(string(object(comment, "user"), "display_name"), "Unknown user");
        if (bool(comment, "pending")) author += " (pending)";
        return new PrComment(comment.get("id").getAsLong(), author, orElse(string(comment, "created_on"), ""),
                orElse(string(object(comment, "content"), "raw"), ""),
                string(object(object(comment, "links"), "html"), "href"));
    }

    private static @Nullable PrThread.Anchor parseAnchor(JsonObject comment) {
        JsonObject inline = object(comment, "inline");
        String path = string(inline, "path");
        return path == null ? null : new PrThread.Anchor(path, integer(inline, "from"), integer(inline, "to"));
    }

    private static String api(PrLink link) {
        return API + "repositories/" + link.fullName() + "/pullrequests/" + link.id();
    }

    private static JsonObject call(RequestBuilder request, @Nullable String body) throws IOException {
        String authorization = PrCredentials.authorizationHeader();
        if (authorization == null) throw new AuthException("No Bitbucket API token is set");
        // Redirects are refused because they would carry the token to another address.
        return request.accept("application/json")
                .followRedirects(false)
                // The response is read from the raw connection, which would leave a gzip body compressed.
                .gzip(false)
                .throwStatusCodeException(false)
                .tuner(connection -> connection.setRequestProperty("Authorization", authorization))
                .connect(r -> {
                    if (body != null) r.write(body);
                    HttpURLConnection connection = (HttpURLConnection) r.getConnection();
                    int status = connection.getResponseCode();
                    // Never the Authorization header.
                    LOG.info(connection.getRequestMethod() + " " + connection.getURL() + " -> " + status);
                    if (status < 200 || status >= 300) throw failure(status, read(connection.getErrorStream()));
                    String text = read(connection.getInputStream());
                    if (text.isBlank()) return new JsonObject();
                    try {
                        return parse(text);
                    } catch (IOException e) {
                        LOG.info("Not a JSON object: " + connection.getContentType() + ", " + text.length() + " characters");
                        throw e;
                    }
                });
    }

    private static JsonObject parse(String text) throws IOException {
        try {
            return JsonParser.parseString(text).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new IOException("Unexpected response from Bitbucket", e);
        }
    }

    private static IOException failure(int status, String response) {
        String detail = null;
        try {
            detail = string(object(parse(response), "error"), "message");
        } catch (IOException ignored) {
            // Not JSON: the status alone has to do.
        }
        String suffix = detail == null ? "" : ": " + detail;
        return switch (status) {
            case 401 -> new AuthException("Bitbucket rejected the API token" + suffix);
            case 403 -> new IOException("The Bitbucket token may not do this (HTTP 403)" + suffix);
            case 404 -> new IOException("Not found on Bitbucket, or the token has no access to it (HTTP 404)" + suffix);
            default -> new IOException("Bitbucket answered HTTP " + status + suffix);
        };
    }

    private static String read(@Nullable InputStream stream) throws IOException {
        if (stream == null) return "";
        try (stream) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static @Nullable JsonElement member(@Nullable JsonObject json, String name) {
        JsonElement value = json == null ? null : json.get(name);
        return value == null || value.isJsonNull() ? null : value;
    }

    private static @Nullable JsonObject object(@Nullable JsonObject json, String name) {
        JsonElement value = member(json, name);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }

    private static @Nullable String string(@Nullable JsonObject json, String name) {
        JsonElement value = member(json, name);
        return value == null ? null : value.getAsString();
    }

    private static @Nullable Integer integer(@Nullable JsonObject json, String name) {
        JsonElement value = member(json, name);
        return value == null ? null : value.getAsInt();
    }

    private static boolean bool(JsonObject json, String name) {
        JsonElement value = member(json, name);
        return value != null && value.getAsBoolean();
    }

    private static String orElse(@Nullable String value, String fallback) {
        return value == null ? fallback : value;
    }
}
