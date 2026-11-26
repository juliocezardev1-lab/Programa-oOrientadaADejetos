package br.com.passeescolar.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import br.com.passeescolar.core.PasseEngine;
import org.json.JSONObject;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Locale;

interface SchoolApi {
    String TEST_ADDRESS = "local:teste";
    String TEST_PASSWORD = "SagradaTeste#2026";

    JSONObject call(String route, String token, JSONObject data) throws Exception;

    static String selectedAddress(SharedPreferences preferences) {
        return preferences.getBoolean("testMode", false) ? TEST_ADDRESS : preferences.getString("address", "");
    }

    static SchoolApi open(Context context, String address, String pin) throws Exception {
        if (TEST_ADDRESS.equals(address)) return new Local(context, true);
        if (address.isEmpty()) return new Local(context, false);
        return new Remote(address, pin);
    }

    final class Local implements SchoolApi {
        private static PasseEngine sharedEngine;
        private static PasseEngine testEngine;
        private final PasseEngine engine;
        Local(Context context, boolean testing) throws IOException {
            synchronized (Local.class) {
                if (testing) {
                    if (testEngine == null) testEngine = PasseEngine.forLocalTest(new EncryptedStore(context, true), TEST_PASSWORD);
                    engine = testEngine;
                } else {
                    if (sharedEngine == null) sharedEngine = new PasseEngine(new EncryptedStore(context, false), null);
                    engine = sharedEngine;
                }
            }
        }
        public JSONObject call(String route, String token, JSONObject data) { return engine.call(route, token, data, "aparelho"); }
    }

    final class Remote implements SchoolApi {
        private final String origin;
        private final SSLContext pinned;
        Remote(String address, String pin) throws Exception {
            URI uri = new URI(address.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null ||
                    uri.getQuery() != null || uri.getFragment() != null || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))) {
                throw new IllegalArgumentException("Informe o endereço HTTPS do servidor, incluindo a porta quando necessário.");
            }
            origin = "https://" + uri.getRawAuthority();
            String normalized = pin.replace(":", "").replace(" ", "").toLowerCase(Locale.ROOT);
            if (normalized.isEmpty()) pinned = null;
            else {
                if (!normalized.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("A impressão digital SHA-256 deve ter 64 caracteres hexadecimais.");
                pinned = SSLContext.getInstance("TLS");
                pinned.init(null, new TrustManager[]{new PinnedCertificate(normalized)}, null);
            }
        }

        public JSONObject call(String route, String token, JSONObject data) throws Exception {
            HttpsURLConnection conn = (HttpsURLConnection) new URI(origin + "/api/v1/" + route).toURL().openConnection();
            try {
                if (pinned != null) conn.setSSLSocketFactory(pinned.getSocketFactory());
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(12000);
                conn.setUseCaches(false);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "application/json");
                if (token != null) conn.setRequestProperty("Authorization", "Bearer " + token);
                byte[] body = data.toString().getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(body.length);
                try (var output = conn.getOutputStream()) { output.write(body); }
                int status = conn.getResponseCode();
                try (var stream = status < 400 ? conn.getInputStream() : conn.getErrorStream()) {
                    if (status == 401 && stream == null) throw new PasseEngine.ApiError(401,
                            token == null ? "Usuário ou senha inválidos." : "Sessão encerrada. Entre novamente.");
                    String type = conn.getContentType();
                    if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("application/json")) throw new IOException("O endereço não respondeu como um servidor de " + PasseEngine.APP_NAME + ".");
                    if (stream == null) throw new IOException("O servidor retornou uma resposta vazia.");
                    JSONObject result = new JSONObject(readBounded(stream, 8 * 1024 * 1024));
                    if (status >= 300) throw new PasseEngine.ApiError(status, result.optString("error", "O servidor recusou a operação."));
                    return result;
                }
            } finally { conn.disconnect(); }
        }
    }

    final class PinnedCertificate implements X509TrustManager {
        private final byte[] digest;
        PinnedCertificate(String pin) {
            digest = new byte[32];
            for (int i = 0; i < digest.length; i++) digest[i] = (byte) Integer.parseInt(pin.substring(i * 2, i * 2 + 2), 16);
        }
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException { throw new CertificateException("Certificado cliente inesperado."); }
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            try {
                if (chain == null || chain.length == 0) throw new CertificateException("Certificado ausente.");
                chain[0].checkValidity();
                byte[] actual = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                if (!MessageDigest.isEqual(digest, actual)) throw new CertificateException("A impressão digital do certificado diverge.");
            } catch (CertificateException failure) { throw failure; }
            catch (Exception failure) { throw new CertificateException(failure); }
        }
        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }

    final class EncryptedStore implements PasseEngine.Store {
        private static final byte[] AAD = "Passe Escolar Android 1".getBytes(StandardCharsets.UTF_8);
        private final AtomicFile file;
        private final String alias;
        EncryptedStore(Context context, boolean testing) {
            file = new AtomicFile(new File(context.getNoBackupFilesDir(), testing ? "passe-test.bin" : "passe.bin"));
            alias = testing ? "passe.database.test.v1" : "passe.database.v1";
        }
        public String load() throws IOException {
            if (!file.getBaseFile().exists()) return null;
            try {
                byte[] encoded = file.readFully();
                if (encoded.length < 30 || encoded[0] != 1) throw new IOException("Formato de armazenamento inválido.");
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, Arrays.copyOfRange(encoded, 1, 13)));
                cipher.updateAAD(AAD);
                return new String(cipher.doFinal(encoded, 13, encoded.length - 13), StandardCharsets.UTF_8);
            } catch (Exception error) { throw new IOException("Não foi possível abrir a base local. Os dados foram preservados.", error); }
        }
        public void save(String data) throws IOException {
            FileOutputStream output = null;
            try {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key(true));
                cipher.updateAAD(AAD);
                byte[] ciphertext = cipher.doFinal(data.getBytes(StandardCharsets.UTF_8));
                byte[] iv = cipher.getIV();
                if (iv.length != 12) throw new IOException("IV incompatível.");
                output = file.startWrite();
                output.write(1);
                output.write(iv);
                output.write(ciphertext);
                file.finishWrite(output);
            } catch (Exception error) {
                if (output != null) file.failWrite(output);
                throw new IOException("Falha ao gravar a base protegida.", error);
            }
        }
        private SecretKey key(boolean create) throws Exception {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            SecretKey key = (SecretKey) store.getKey(alias, null);
            if (key != null) return key;
            if (!create) throw new IOException("Chave de armazenamento indisponível.");
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
            return generator.generateKey();
        }
    }

    static String readBounded(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int bytes;
        while ((bytes = input.read(buffer)) != -1) {
            if (result.size() + bytes > limit) throw new IOException("Resposta muito grande.");
            result.write(buffer, 0, bytes);
        }
        return result.toString("UTF-8");
    }
}
