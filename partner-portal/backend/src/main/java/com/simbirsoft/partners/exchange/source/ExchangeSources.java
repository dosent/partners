package com.simbirsoft.partners.exchange.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Read-only source connectors for Exchange. Credentials are scoped to the configured HTTPS origin. */
public final class ExchangeSources {
    private static final int PAGE_SIZE = 100;
    private static final int MAX_EMPLOYEES = 20_000;
    private static final int MAX_CV = 20 * 1024 * 1024;
    private static final String JIRA_FIELDS =
            "summary,project,status,updated,customfield_10710,customfield_17400";
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json;

    public ExchangeSources(ObjectMapper json) {
        this.json = json;
    }

    public record Connection(URI baseUrl, String login, String secret) {
        public Connection {
            Objects.requireNonNull(baseUrl);
            requireHttps(baseUrl);
            if (baseUrl.getRawQuery() != null || baseUrl.getRawFragment() != null
                    || !baseUrl.normalize().equals(baseUrl) || secret == null || secret.isBlank()) {
                throw new IllegalArgumentException("Invalid source connection");
            }
        }

        @Override
        public String toString() {
            return "Connection[" + baseUrl + "]";
        }

        private String authorization() {
            if (login == null || login.isBlank()) {
                return "Bearer " + secret;
            }
            return "Basic " + Base64.getEncoder().encodeToString((login + ":" + secret)
                    .getBytes(StandardCharsets.UTF_8));
        }
    }

    public record Employee(String id, String key, String name, String direction, String status,
            String updated, String cvLink, String cvUpdated) {}

    public record Cv(String filename, String contentType, byte[] bytes) {}

    public List<Employee> employees(Connection jira, String jql) throws IOException, InterruptedException {
        if (jql == null || jql.isBlank()) {
            throw new IllegalArgumentException("JQL is required");
        }
        var result = new ArrayList<Employee>();
        var seen = new HashSet<String>();
        int total = -1;
        do {
            URI uri = URI.create(jira.baseUrl().toString().replaceAll("/+$", "") + "/rest/api/2/search?jql="
                    + URLEncoder.encode(jql, StandardCharsets.UTF_8) + "&startAt=" + result.size()
                    + "&maxResults=" + PAGE_SIZE + "&fields=" + JIRA_FIELDS);
            JsonNode page = json.readTree(get(jira, uri, "application/json", 4 * 1024 * 1024));
            if (page == null || !page.path("total").isIntegralNumber()
                    || !page.path("issues").isArray() || page.path("startAt").asInt(-1) != result.size()) {
                throw new IOException("Unexpected Jira search response");
            }
            int reported = page.path("total").asInt(-1);
            if (reported < 0 || reported > MAX_EMPLOYEES || total != -1 && total != reported) {
                throw new IOException("Jira result set exceeded limits or changed during pagination");
            }
            total = reported;
            JsonNode issues = page.path("issues");
            if (issues.size() > total - result.size() || issues.isEmpty() && result.size() < total) {
                throw new IOException("Incomplete Jira search response");
            }
            for (JsonNode issue : issues) {
                JsonNode fields = issue.path("fields");
                String id = required(issue, "id");
                if (!id.matches("[0-9]{1,100}") || !seen.add(id)) {
                    throw new IOException("Invalid or repeated Jira issue ID");
                }
                result.add(new Employee(id, required(issue, "key"), required(fields, "summary"),
                        required(fields.path("project"), "key"), required(fields.path("status"), "name"),
                        required(fields, "updated"), fields.path("customfield_10710").asText(null),
                        fields.path("customfield_17400").asText(null)));
            }
        } while (result.size() < total);
        return List.copyOf(result);
    }

    public Cv downloadCv(Connection cloud, URI fileUri) throws IOException, InterruptedException {
        requireSameOrigin(cloud.baseUrl(), fileUri);
        String path = fileUri.getPath();
        String filename = path.substring(path.lastIndexOf('/') + 1);
        String lower = filename.toLowerCase(Locale.ROOT);
        String type;
        if (lower.endsWith(".pdf")) {
            type = "application/pdf";
        } else if (lower.endsWith(".docx")) {
            type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        } else {
            throw new IOException("Select a direct PDF or DOCX file URL");
        }
        byte[] bytes = get(cloud, fileUri, type, MAX_CV);
        boolean pdf = startsWith(bytes, "%PDF-");
        boolean zip = startsWith(bytes, "PK\u0003\u0004");
        if (!(lower.endsWith(".pdf") ? pdf : zip)) {
            throw new IOException("Cloud response does not match the selected file format");
        }
        return new Cv(filename, type, bytes);
    }

    private byte[] get(Connection connection, URI uri, String accept, int limit)
            throws IOException, InterruptedException {
        requireSameOrigin(connection.baseUrl(), uri);
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(40))
                .header("Accept", accept).header("Authorization", connection.authorization()).GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream input = response.body()) {
            if (response.statusCode() != 200) {
                throw new IOException("Source returned HTTP " + response.statusCode());
            }
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) {
                throw new IOException("Source response exceeded the size limit");
            }
            return bytes;
        }
    }

    private static boolean startsWith(byte[] bytes, String prefix) {
        byte[] expected = prefix.getBytes(StandardCharsets.US_ASCII);
        return bytes.length >= expected.length
                && java.util.Arrays.equals(bytes, 0, expected.length, expected, 0, expected.length);
    }

    private static String required(JsonNode object, String field) throws IOException {
        String value = object.path(field).asText();
        if (value.isBlank()) {
            throw new IOException("Missing Jira field: " + field);
        }
        return value;
    }

    private static void requireHttps(URI uri) {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("An HTTPS source URL without embedded credentials is required");
        }
    }

    private static void requireSameOrigin(URI base, URI uri) {
        requireHttps(uri);
        if (!base.getHost().equalsIgnoreCase(uri.getHost()) || port(base) != port(uri)) {
            throw new IllegalArgumentException("Source URL does not match the configured origin");
        }
    }

    private static int port(URI uri) {
        return uri.getPort() < 0 ? 443 : uri.getPort();
    }
}
