package br.com.passeescolar.android;

import android.app.Activity;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import br.com.passeescolar.core.PasseEngine;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.function.Consumer;

final class DeviceSecurity {
    private DeviceSecurity() { }

    static boolean available(Activity activity) {
        BiometricManager manager = activity.getSystemService(BiometricManager.class);
        return manager != null && manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS;
    }

    static String alias(String account) { return "passe.approval." + PasseEngine.digest(account); }

    static String publicKey(String alias, boolean create) throws Exception {
        KeyStore store = keyStore();
        if (store.containsAlias(alias)) return PasseEngine.encode(store.getCertificate(alias).getPublicKey().getEncoded());
        if (!create) return "";
        KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
        generator.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true).build());
        return PasseEngine.encode(generator.generateKeyPair().getPublic().getEncoded());
    }

    static void removeKey(String alias) throws Exception { keyStore().deleteEntry(alias); }

    static CancellationSignal sign(Activity activity, String alias, String message, Consumer<String> complete, Consumer<String> fail) throws Exception {
        PrivateKey key = (PrivateKey) keyStore().getKey(alias, null);
        if (key == null) throw new IllegalStateException("Cadastre a biometria deste aparelho em Segurança.");
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(key);
        CancellationSignal signal = new CancellationSignal();
        BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
                .setTitle(PasseEngine.APP_NAME).setSubtitle("Autorização do professor")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).setConfirmationRequired(true)
                .setNegativeButton("Cancelar", activity.getMainExecutor(), (dialog, which) -> fail.accept("Confirmação cancelada."))
                .build();
        prompt.authenticate(new BiometricPrompt.CryptoObject(signature), signal, activity.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                try {
                    Signature authorized = result.getCryptoObject().getSignature();
                    authorized.update(message.getBytes(StandardCharsets.UTF_8));
                    complete.accept(PasseEngine.encode(authorized.sign()));
                } catch (Exception error) { fail.accept("O aparelho não conseguiu assinar a confirmação."); }
            }
            @Override public void onAuthenticationError(int code, CharSequence message) { fail.accept(message.toString()); }
        });
        return signal;
    }

    private static KeyStore keyStore() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }
}
