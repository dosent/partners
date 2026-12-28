package com.simbirsoft.partners.exchange;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.simbirsoft.partners.exchange.source.ExchangeSources.Connection;

import javax.crypto.SecretKey;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.util.Objects;

/** Persistent encrypted settings for a single Exchange process. */
public final class ExchangeSettingsStore {
    private final Path file;
    private final SecretKey installationKey;
    private final ObjectMapper json;

    public ExchangeSettingsStore(Path file, SecretKey installationKey, ObjectMapper json) {
        this.file = file.toAbsolutePath();
        this.installationKey = Objects.requireNonNull(installationKey);
        this.json = Objects.requireNonNull(json);
    }

    public enum Mode { FILE, REST, HYBRID }

    public record Settings(Connection jira, String jql, Connection cloud, URI portal, Mode mode) {
        public Settings {
            Objects.requireNonNull(mode);
            if (portal != null && (!"https".equalsIgnoreCase(portal.getScheme()) || portal.getHost() == null
                    || portal.getRawUserInfo() != null || portal.getRawQuery() != null
                    || portal.getRawFragment() != null)) {
                throw new IllegalArgumentException("Invalid portal address");
            }
            if (mode != Mode.FILE && portal == null) {
                throw new IllegalArgumentException("A portal address is required for network exchange");
            }
        }

        public SettingsView view() {
            return new SettingsView(endpoint(jira), jql, endpoint(cloud), portal, mode);
        }

        private static ConnectionView endpoint(Connection connection) {
            return connection == null ? null : new ConnectionView(connection.baseUrl(), connection.login(), true);
        }
    }

    public record ConnectionView(URI baseUrl, String login, boolean secretConfigured) {}

    public record SettingsView(ConnectionView jira, String jql, ConnectionView cloud, URI portal, Mode mode) {}

    public synchronized Settings load() throws IOException, GeneralSecurityException {
        if (Files.notExists(file)) {
            return new Settings(null, null, null, null, Mode.FILE);
        }
        try (var input = Files.newInputStream(file)) {
            byte[] encrypted = input.readNBytes(64 * 1024 + 1);
            if (encrypted.length > 64 * 1024) {
                throw new IOException("Exchange settings exceed the size limit");
            }
            return json.readValue(ExchangeEnvelope.open(installationKey, ExchangeEnvelope.Kind.SETTINGS, encrypted),
                    Settings.class);
        }
    }

    public synchronized void save(Settings settings) throws IOException, GeneralSecurityException {
        byte[] encrypted = ExchangeEnvelope.seal(installationKey, ExchangeEnvelope.Kind.SETTINGS,
                json.writeValueAsBytes(settings));
        if (encrypted.length > 64 * 1024) {
            throw new IOException("Exchange settings exceed the size limit");
        }
        Path parent = file.getParent();
        Files.createDirectories(parent, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        Path temporary = Files.createTempFile(parent, ".settings-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            Files.write(temporary, encrypted);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
