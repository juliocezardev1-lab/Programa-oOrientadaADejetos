package br.com.passeescolar.server;

import br.com.passeescolar.core.PasseEngine;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.json.JSONObject;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.Executors;

public final class PasseServer {
    private static final String PREFIX = "/api/v1/";
    private static final int MAX_BODY = 65_536;

    public static void main(String[] args) throws Exception {
        String bind = value(args, "--bind", "127.0.0.1");
        int port = Integer.parseInt(value(args, "--port", "8443"));
        Path data = Path.of(value(args, "--data", "passe-data")).toAbsolutePath().normalize();
        Path keyPath = Path.of(value(args, "--keystore", "passe-tls.p12"));
        String tlsSecret = System.getenv("PASSE_TLS_PASSWORD");
        if (tlsSecret == null || tlsSecret.isEmpty()) throw new IllegalArgumentException("Defina PASSE_TLS_PASSWORD com a senha do certificado.");
        char[] secret = tlsSecret.toCharArray();
        KeyStore tls = KeyStore.getInstance("PKCS12");
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        try {
            try (var stream = Files.newInputStream(keyPath)) { tls.load(stream, secret); }
            keyManagers.init(tls, secret);
        } finally { Arrays.fill(secret, '\0'); }
        String alias = tls.aliases().nextElement();
        byte[] fingerprint = MessageDigest.getInstance("SHA-256").digest(tls.getCertificate(alias).getEncoded());
        Files.createDirectories(data);
        FileChannel lockFile = FileChannel.open(data.resolve("server.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock lock = lockFile.tryLock();
        if (lock == null) throw new IOException("Outra instância já usa esta pasta de dados.");
        try {
            String initialCode = PasseEngine.randomToken(18);
            PasseEngine engine = new PasseEngine(new FileStore(data.resolve("escola.json")), initialCode);
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(keyManagers.getKeyManagers(), null, null);
            HttpsServer server = HttpsServer.create(new InetSocketAddress(bind, port), 40);
            server.setHttpsConfigurator(new HttpsConfigurator(ssl));
            var executor = Executors.newFixedThreadPool(8);
            server.setExecutor(executor);
            server.createContext(PREFIX, exchange -> handle(engine, exchange));
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.stop(1);
                executor.shutdownNow();
                try { lock.release(); lockFile.close(); } catch (IOException ignored) { }
            }));
            server.start();
            System.out.println(PasseEngine.APP_NAME + " disponível em https://" + bind + ":" + port);
            System.out.println("Impressão SHA-256 do certificado: " + HexFormat.of().withUpperCase().formatHex(fingerprint));
            if (!engine.initialized()) System.out.println("Código temporário para ativar o primeiro ADM: " + initialCode);
        } catch (Exception failure) {
            lock.release();
            lockFile.close();
            throw failure;
        }
    }

    private static void handle(PasseEngine engine, HttpExchange exchange) throws IOException {
        int status = 200;
        JSONObject response;
        try {
            if (!exchange.getRequestMethod().equals("POST")) throw new PasseEngine.ApiError(405, "Use POST.");
            String type = exchange.getRequestHeaders().getFirst("Content-Type");
            if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("application/json")) throw new PasseEngine.ApiError(415, "Envie JSON.");
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String token = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : null;
            byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) throw new PasseEngine.ApiError(413, "Requisição muito grande.");
            JSONObject input = new JSONObject(new String(body, StandardCharsets.UTF_8));
            String route = exchange.getRequestURI().getPath().substring(PREFIX.length());
            response = engine.call(route, token, input, exchange.getRemoteAddress().getAddress().getHostAddress());
        } catch (PasseEngine.ApiError error) {
            status = error.status;
            response = PasseEngine.obj("error", error.getMessage());
        } catch (org.json.JSONException error) {
            status = 400;
            response = PasseEngine.obj("error", "JSON inválido.");
        } catch (RuntimeException error) {
            status = 500;
            response = PasseEngine.obj("error", "Falha ao processar a requisição.");
        }
        byte[] bytes = response.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) { output.write(bytes); }
        finally { exchange.close(); }
    }

    private static String value(String[] args, String name, String fallback) {
        for (int i = 0; i < args.length; i++) {
            if (name.equals(args[i])) {
                if (i + 1 >= args.length) throw new IllegalArgumentException("Parâmetro sem valor " + name);
                return args[i + 1];
            }
        }
        return fallback;
    }

    private static final class FileStore implements PasseEngine.Store {
        private final Path file;
        FileStore(Path file) { this.file = file; }
        public String load() throws IOException { return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null; }
        public void save(String data) throws IOException {
            Path temporary;
            try {
                temporary = Files.createTempFile(file.getParent(), "escola-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } catch (UnsupportedOperationException error) {
                temporary = Files.createTempFile(file.getParent(), "escola-", ".tmp");
            }
            try {
                Files.writeString(temporary, data, StandardCharsets.UTF_8);
                try (FileChannel stream = FileChannel.open(temporary, StandardOpenOption.WRITE)) { stream.force(true); }
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(temporary); }
        }
    }
}
