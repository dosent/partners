package com.simbirsoft.partners.exchange.standalone;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.simbirsoft.partners.exchange.ExchangeSettingsStore;
import com.simbirsoft.partners.exchange.ExchangeFileTransfer;
import com.simbirsoft.partners.exchange.source.ExchangeSources;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

public final class ExchangeApplication {
    private static final String DEFAULT_JQL = """
            project in (PM, BACK, QA, SDET, ANALYTICS, DVOPS, FRONT, MOBILE, WEB, DESIGNER, WEB1C, DAI)
            AND issuetype = Epic ORDER BY Rank ASC
            """;

    private final ExchangeSettingsStore store;
    private final ExchangeSources sources;
    private final ExchangeFileTransfer transfer;
    private final ObjectMapper json;
    private final byte[] authorization;
    private final String csrf = UUID.randomUUID().toString();

    private ExchangeApplication(ExchangeSettingsStore store, ExchangeSources sources, ExchangeFileTransfer transfer,
            ObjectMapper json, String password) {
        this.store = store;
        this.sources = sources;
        this.transfer = transfer;
        this.json = json;
        this.authorization = ("Basic " + Base64.getEncoder().encodeToString(
                ("admin:" + password).getBytes(StandardCharsets.UTF_8))).getBytes(StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws IOException {
        var mapper = new ObjectMapper().findAndRegisterModules();
        byte[] key = Base64.getDecoder().decode(required("EXCHANGE_INSTALLATION_KEY"));
        if (key.length != 32) throw new IllegalArgumentException("Invalid Exchange installation key length");
        var store = new ExchangeSettingsStore(
                Path.of(System.getenv().getOrDefault("EXCHANGE_DATA_DIR", "exchange-data"), "settings.pex"),
                new SecretKeySpec(key, "AES"), mapper);
        Path data = Path.of(System.getenv().getOrDefault("EXCHANGE_DATA_DIR", "exchange-data"));
        var transfer = new ExchangeFileTransfer(data.resolve("packages"), mapper,
                transferKey("EXCHANGE_OUTGOING_KEY"), transferKey("EXCHANGE_INCOMING_KEY"));
        var app = new ExchangeApplication(store, new ExchangeSources(mapper), transfer, mapper,
                required("EXCHANGE_ADMIN_PASSWORD"));
        int port = Integer.parseInt(System.getenv().getOrDefault("EXCHANGE_PORT", "8090"));
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.createContext("/", app::handle);
        server.start();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String sent = exchange.getRequestHeaders().getFirst("Authorization");
            if (sent == null || !MessageDigest.isEqual(authorization, sent.getBytes(StandardCharsets.UTF_8))) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"Partners Exchange\"");
                reply(exchange, 401, "<p>Требуется вход администратора.</p>");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            try {
                if (method.equals("GET") && path.equals("/")) {
                    reply(exchange, 200, page(""));
                    return;
                }
                if (method.equals("GET") && path.equals("/receipt.js")) {
                    send(exchange, 200, "text/javascript; charset=utf-8", RECEIPT_SCRIPT.getBytes(StandardCharsets.UTF_8));
                    return;
                }
                if (method.equals("POST") && path.equals("/packages")) {
                    issue(exchange);
                    return;
                }
                if (method.equals("POST") && path.equals("/receipts")) {
                    accept(exchange);
                    return;
                }
                if (!method.equals("POST") || !path.equals("/settings")) {
                    reply(exchange, 404, "<p>Страница не найдена.</p>");
                    return;
                }
                var form = form(exchange);
                if (!csrf.equals(form.get("csrf"))) {
                    reply(exchange, 403, "<p>Обновите страницу и повторите действие.</p>");
                    return;
                }
                var previous = store.load();
                var jira = connection(form, "jira", previous.jira());
                var cloud = connection(form, "cloud", previous.cloud());
                String jql = form.getOrDefault("jql", DEFAULT_JQL).strip();
                var draft = new ExchangeSettingsStore.Settings(jira, jql, cloud, previous.portal(), previous.mode());
                switch (form.getOrDefault("action", "")) {
                    case "save" -> {
                        store.save(draft);
                        reply(exchange, 200, page("Настройки сохранены."));
                    }
                    case "jira" -> {
                        if (jira == null) throw new IllegalArgumentException("Заполните подключение к Jira");
                        int count = sources.employees(jira, jql).size();
                        reply(exchange, 200, page("Jira вернула карточек: " + count));
                    }
                    case "cloud" -> {
                        if (cloud == null) throw new IllegalArgumentException("Заполните подключение к OwnCloud");
                        var cv = sources.downloadCv(cloud, URI.create(form.getOrDefault("sample", "")));
                        reply(exchange, 200, page("CV получено: " + cv.filename()));
                    }
                    default -> reply(exchange, 400, page("Неизвестное действие."));
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                reply(exchange, 503, "<p>Проверка прервана.</p>");
            } catch (Exception error) {
                reply(exchange, 422, "<p>Проверьте адрес, права доступа и введённые настройки.</p>"
                        + "<p><a href=\"/\">К настройкам</a></p>");
            }
        }
    }

    private void issue(HttpExchange exchange) throws Exception {
        var form = form(exchange);
        if (!csrf.equals(form.get("csrf"))) {
            reply(exchange, 403, "<p>Обновите страницу и повторите действие.</p>");
            return;
        }
        var records = json.readTree(form.getOrDefault("records", ""));
        if (records == null || !records.isArray() || records.isEmpty()) {
            throw new IllegalArgumentException("Expected a non-empty list of operations");
        }
        var attachments = new HashMap<String, byte[]>();
        for (var row : records) {
            var cv = row.path("payload").path("cv");
            if (!cv.isMissingNode()) {
                var cloud = store.load().cloud();
                if (cloud == null) throw new IllegalArgumentException("OwnCloud connection is required");
                var reference = (com.fasterxml.jackson.databind.node.ObjectNode) cv;
                var file = sources.downloadCv(cloud, URI.create(reference.remove("sourceUrl").asText()));
                String extension = file.contentType().equals("application/pdf") ? ".pdf" : ".docx";
                String path = "attachments/" + row.path("employeeId").asText() + "/cv" + extension;
                reference.put("path", path).put("fileName", file.filename())
                        .put("contentType", file.contentType()).put("size", file.bytes().length)
                        .put("sha256", java.util.HexFormat.of().formatHex(
                                MessageDigest.getInstance("SHA-256").digest(file.bytes())));
                attachments.put(path, file.bytes());
            }
        }
        var issued = transfer.issue(records, attachments, "INCREMENTAL");
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=package-" + issued.id() + ".pex");
        send(exchange, 200, "application/octet-stream", issued.bytes());
    }

    private void accept(HttpExchange exchange) throws Exception {
        if (!csrf.equals(exchange.getRequestHeaders().getFirst("X-Exchange-CSRF"))) {
            send(exchange, 403, "text/plain; charset=utf-8", "Обновите страницу.".getBytes(StandardCharsets.UTF_8));
            return;
        }
        int limit = 2 * 1024 * 1024;
        byte[] file = exchange.getRequestBody().readNBytes(limit + 1);
        if (file.length > limit) {
            send(exchange, 413, "text/plain; charset=utf-8", "Квитанция слишком большая.".getBytes(StandardCharsets.UTF_8));
            return;
        }
        var receipt = transfer.accept(file);
        long applied = receipt.results().stream().filter(result -> result.confirmsApplication()).count();
        send(exchange, 200, "text/plain; charset=utf-8", ("Квитанция принята. Применено операций: "
                + applied + " из " + receipt.results().size()).getBytes(StandardCharsets.UTF_8));
    }

    private static final String RECEIPT_SCRIPT = """
            document.querySelector('#receipt').addEventListener('submit', async event => {
              event.preventDefault();
              const form = event.currentTarget;
              const status = document.querySelector('#receipt-status');
              const file = form.elements.file.files[0];
              if (!file) return;
              const button = form.querySelector('button');
              button.disabled = true;
              try {
                const response = await fetch('/receipts', {
                  method: 'POST',
                  headers: {'Content-Type': 'application/octet-stream', 'X-Exchange-CSRF': form.elements.csrf.value},
                  body: file
                });
                status.textContent = response.ok ? await response.text() : 'Квитанция отклонена.';
              } catch {
                status.textContent = 'Не удалось загрузить квитанцию.';
              } finally {
                button.disabled = false;
              }
            });
            """;

    private String page(String message) throws Exception {
        var settings = store.load().view();
        return """
                <main>
                <h1>Partners Exchange</h1>
                <p role="status">%s</p>
                <form method="post" action="/settings" autocomplete="off">
                <input type="hidden" name="csrf" value="%s">
                <fieldset><legend>Jira</legend>
                %s
                <label>JQL<textarea name="jql" rows="4">%s</textarea></label>
                <button name="action" value="jira">Проверить Jira</button>
                </fieldset>
                <fieldset><legend>OwnCloud</legend>
                %s
                <label>Прямая ссылка на тестовое CV<input name="sample" type="url"></label>
                <button name="action" value="cloud">Проверить загрузку CV</button>
                </fieldset>
                <button name="action" value="save">Сохранить настройки</button>
                </form>
                <h2>Файловый обмен</h2>
                <form method="post" action="/packages">
                <input type="hidden" name="csrf" value="%s">
                <label>Подготовленные операции (JSON)<textarea name="records" rows="8" required></textarea></label>
                <button>Сформировать защищённый ZIP</button>
                </form>
                <form id="receipt">
                <input type="hidden" name="csrf" value="%s">
                <label>Квитанция портала<input name="file" type="file" accept=".pex" required></label>
                <button>Загрузить квитанцию</button>
                </form>
                <p id="receipt-status" role="status"></p>
                <script defer src="/receipt.js"></script>
                </main>
                """.formatted(escape(message), csrf, fields("jira", settings.jira()),
                escape(settings.jql() == null ? DEFAULT_JQL : settings.jql()), fields("cloud", settings.cloud()), csrf, csrf);
    }

    private static String fields(String key, ExchangeSettingsStore.ConnectionView settings) {
        return """
                <label>Адрес<input name="%1$sUrl" type="url" value="%2$s"></label>
                <label>Логин<input name="%1$sLogin" value="%3$s"></label>
                <label>Пароль или токен<input name="%1$sSecret" type="password"
                autocomplete="new-password" placeholder="%4$s"></label>
                """.formatted(key, settings == null ? "" : escape(settings.baseUrl().toString()),
                settings == null ? "" : escape(settings.login()), settings == null ? "" : "Сохранён");
    }

    private static ExchangeSources.Connection connection(Map<String, String> form, String prefix,
            ExchangeSources.Connection previous) {
        String address = form.getOrDefault(prefix + "Url", "").strip();
        String login = form.getOrDefault(prefix + "Login", "").strip();
        String secret = form.getOrDefault(prefix + "Secret", "");
        if (address.isEmpty() && login.isEmpty() && secret.isEmpty()) return null;
        URI uri = URI.create(address);
        if (secret.isEmpty() && previous != null && previous.baseUrl().equals(uri)
                && java.util.Objects.equals(previous.login(), login)) {
            secret = previous.secret();
        }
        return new ExchangeSources.Connection(uri, login, secret);
    }

    private static Map<String, String> form(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.startsWith("application/x-www-form-urlencoded")) {
            throw new IllegalArgumentException("Invalid form encoding");
        }
        byte[] body = exchange.getRequestBody().readNBytes(32769);
        if (body.length > 32768) throw new IllegalArgumentException("Form is too large");
        var result = new HashMap<String, String>();
        for (String entry : new String(body, StandardCharsets.UTF_8).split("&")) {
            String[] pair = entry.split("=", 2);
            if (pair.length != 2 || result.putIfAbsent(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(pair[1], StandardCharsets.UTF_8)) != null) {
                throw new IllegalArgumentException("Invalid form field");
            }
        }
        return result;
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = ("""
                <!doctype html><html lang="ru"><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Partners Exchange</title>
                <style>
                body{font:16px system-ui;margin:32px auto;padding:0 20px;max-width:760px}
                label,input,textarea{display:block;width:100%;box-sizing:border-box}
                fieldset{margin-bottom:20px;padding:20px}input,textarea,button{font:inherit;padding:8px;margin:6px 0 12px}
                </style>
                """ + body + "</html>").getBytes(StandardCharsets.UTF_8);
        send(exchange, status, "text/html; charset=utf-8", bytes);
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] bytes) throws IOException {
        var headers = exchange.getResponseHeaders();
        headers.set("Content-Type", type);
        headers.set("Cache-Control", "no-store");
        headers.set("Content-Security-Policy", "default-src 'none'; script-src 'self'; connect-src 'self'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'");
        headers.set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static SecretKeySpec transferKey(String name) {
        byte[] bytes = Base64.getDecoder().decode(required(name));
        if (bytes.length != 32) throw new IllegalArgumentException("Invalid exchange key length");
        return new SecretKeySpec(bytes, "AES");
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(key + " is required");
        return value;
    }
}
