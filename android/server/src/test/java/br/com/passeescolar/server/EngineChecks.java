package br.com.passeescolar.server;

import br.com.passeescolar.core.PasseEngine;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static br.com.passeescolar.core.PasseEngine.obj;

public final class EngineChecks {
    private static final String INITIAL = "senha-temporaria-ficticia";
    private static final String PERSONAL = "senha-pessoal-ficticia";
    private static final String ADMIN = "senha-admin-ficticia";
    private static final String BOOT = "codigo-inicial-de-teste";
    private static final class Store implements PasseEngine.Store {
        String text;
        boolean unavailable;
        public String load() { return text; }
        public void save(String data) throws IOException {
            if (unavailable) throw new IOException("simulated write failure");
            text = data;
        }
    }
    private static PasseEngine engine;
    private static int checks;
    private static long now = System.currentTimeMillis();

    public static void main(String[] args) throws Exception {
        Store store = new Store();
        engine = new PasseEngine(store, BOOT, () -> now);
        assertThat(!call("boot", null, obj()).getBoolean("initialized"), "empty database");
        JSONObject setup = obj("school", "Escola Teste", "name", "Admin Teste", "username", "admin", "password", ADMIN, "setupCode", "wrong");
        rejects(403, () -> call("setup", null, setup), "remote bootstrap requires server code");
        setup.put("setupCode", BOOT);
        call("setup", null, setup);
        rejects(409, () -> call("setup", null, setup), "bootstrap cannot be replayed");
        rejects(401, () -> call("state", null, obj()), "state requires authenticated session");
        String admin = login("admin", ADMIN);
        String teacher = staff(admin, "teacher", "teacher");
        String coordinator = staff(admin, "coord", "coord");
        String gate = staff(admin, "gate", "gate");
        JSONObject adminView = call("state", admin, obj());
        String teacherId = locate(adminView.getJSONArray("staff"), "username", "teacher").getString("id");
        String gateId = locate(adminView.getJSONArray("staff"), "username", "gate").getString("id");
        assertThat(!adminView.toString().contains("passwordHash") && !adminView.toString().contains(INITIAL), "credentials excluded from views");
        call("admin/class", admin, obj("name", "Turma A", "shift", "Manhã", "teacherId", teacherId));
        call("admin/class", admin, obj("name", "Turma B", "shift", "Tarde"));
        JSONArray classes = call("state", admin, obj()).getJSONArray("classes");
        String classA = locate(classes, "name", "Turma A").getString("id");
        String classB = locate(classes, "name", "Turma B").getString("id");
        addStudent(admin, "Aluno A", "A1", classA);
        addStudent(admin, "Aluno B", "A2", classA);
        addStudent(admin, "Aluno C", "B1", classB);
        JSONArray students = call("state", admin, obj()).getJSONArray("students");
        String studentA = locate(students, "enrollment", "A1").getString("id");
        String studentB = locate(students, "enrollment", "A2").getString("id");
        String studentC = locate(students, "enrollment", "B1").getString("id");
        assertThat(call("state", teacher, obj()).getJSONArray("students").length() == 2, "teacher sees assigned class only");
        rejects(403, () -> call("admin/student", teacher, obj("name", "Aluno X", "enrollment", "X1", "classId", classA)), "teacher cannot change registry");
        rejects(403, () -> secure("pass/issue", "approve", teacher, PERSONAL, draft(studentC, "bathroom")), "teacher cannot authorize a different class");
        rejects(403, () -> secure("pass/issue", "approve", gate, PERSONAL, draft(studentA, "bathroom")), "gate cannot authorize");
        JSONObject draftA = draft(studentA, "bathroom");
        JSONObject draftB = draft(studentB, "bathroom");
        String proofA = passwordProof("approve", teacher, PERSONAL, draftA);
        rejects(403, () -> call("pass/issue", teacher, obj("proof", proofA, "payload", draftB)), "proof bound to authorization payload");
        rejects(403, () -> call("pass/issue", teacher, obj("proof", proofA, "payload", draftA)), "proof cannot be reused after mismatch");
        String raceA = passwordProof("approve", teacher, PERSONAL, draftA);
        String raceB = passwordProof("approve", teacher, PERSONAL, draftB);
        var pool = Executors.newFixedThreadPool(2);
        JSONObject pass;
        try {
            var resultA = pool.submit(() -> tryIssue(teacher, draftA, raceA));
            var resultB = pool.submit(() -> tryIssue(teacher, draftB, raceB));
            JSONObject a = resultA.get();
            JSONObject b = resultB.get();
            assertThat((a.has("pass") && b.optInt("status") == 409) || (b.has("pass") && a.optInt("status") == 409), "concurrent approvals respect class capacity");
            pass = (a.has("pass") ? a : b).getJSONObject("pass");
        } finally { pool.shutdownNow(); }
        JSONObject other = pass.getString("studentId").equals(studentA) ? draftB : draftA;
        JSONObject duplicate = pass.getString("studentId").equals(studentA) ? draftA : draftB;
        rejects(409, () -> secure("pass/issue", "approve", teacher, PERSONAL, duplicate), "duplicate open authorization blocked");
        assertThat(secure("pass/issue", "approve", teacher, PERSONAL, other.put("priority", true)).getJSONObject("pass").getBoolean("priority"), "urgent priority is explicit");
        String passCode = pass.getString("code");
        assertThat(call("gate/lookup", gate, obj("method", "code", "value", passCode)).getJSONObject("pass").getString("status").equals("approved"), "gate locates approved code");
        assertThat(confirm(gate, pass, "code", passCode, "out", false).getString("status").equals("out"), "code records departure");
        rejects(409, () -> confirm(gate, pass, "code", passCode, "out", false), "departure cannot be recorded twice");
        rejects(409, () -> confirm(gate, pass, "code", passCode, "return", false), "bathroom return waits five minutes");
        now += PasseEngine.BATHROOM_MINIMUM;
        assertThat(confirm(gate, pass, "code", passCode, "return", false).getString("status").equals("returned"), "code records return");
        rejects(404, () -> confirm(gate, pass, "code", passCode, "return", false), "completed code cannot be reused");
        String returningStudent = pass.getString("studentId");
        JSONObject exit = draft(returningStudent, "exit").put("guardian", "Responsável fictício").put("reference", "PROTO-TESTE").put("priority", true);
        JSONObject request = secure("pass/issue", "approve", teacher, PERSONAL, exit).getJSONObject("pass");
        assertThat(request.getString("status").equals("pending") && request.getString("code").isEmpty(), "teacher requests coordinated school exit");
        JSONObject decision = obj("id", request.getString("id"), "approve", true);
        rejects(403, () -> secure("pass/resolve", "resolve", teacher, PERSONAL, decision), "teacher cannot approve external exit");
        JSONObject released = secure("pass/resolve", "resolve", coordinator, PERSONAL, decision).getJSONObject("pass");
        rejects(400, () -> confirm(gate, released, "code", released.getString("code"), "out", false), "gate must attest responsible adult check");
        assertThat(confirm(gate, released, "code", released.getString("code"), "out", true).getString("status").equals("closed"), "coordinated exit closes after attestation");
        JSONObject card = secure("card/prepare", "card", admin, ADMIN, obj("studentId", returningStudent, "revoke", false));
        JSONObject finish = obj("ticket", card.getString("ticket"), "tag", card.getString("tag"));
        rejects(403, () -> call("card/finish", gate, finish), "gate cannot finalize NFC registration");
        call("card/finish", admin, finish);
        rejects(403, () -> call("card/finish", admin, finish), "NFC enrollment ticket is one use");
        assertThat(!store.text.contains(card.getString("tag")), "stored NFC identifier is hashed");
        JSONObject next = secure("pass/issue", "approve", teacher, PERSONAL, draft(returningStudent, "bathroom").put("priority", true)).getJSONObject("pass");
        assertThat(confirm(gate, next, "nfc", card.getString("tag"), "out", false).getString("status").equals("out"), "NFC token confirms linked active pass");
        secure("card/prepare", "card", admin, ADMIN, obj("studentId", returningStudent, "revoke", true));
        rejects(404, () -> call("gate/lookup", gate, obj("method", "nfc", "value", card.getString("tag"))), "revoked NFC token rejected");
        now += PasseEngine.BATHROOM_MINIMUM;
        confirm(gate, next, "code", next.getString("code"), "return", false);
        JSONObject settings = call("state", admin, obj()).getJSONObject("settings");
        settings.put("requireBiometric", true);
        rejects(409, () -> secure("admin/settings", "settings", admin, ADMIN, settings), "administrator needs enrolled key before requiring biometric approval");
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair signer = generator.generateKeyPair();
        KeyPair otherKey = generator.generateKeyPair();
        String keyId = enroll(admin, ADMIN, signer);
        secure("admin/settings", "settings", admin, ADMIN, settings.put("manual", false));
        rejects(403, () -> passwordProof("approve", admin, ADMIN, draft(studentC, "office")), "biometric policy blocks approval by password");
        rejects(403, () -> call("gate/lookup", gate, obj("method", "code", "value", "PE-TESTCODE")), "manual policy is enforced by API");
        JSONObject bioDraft = draft(studentC, "office");
        JSONObject options = call("verify/options", admin, obj("kind", "approve", "payload", bioDraft, "keyId", keyId));
        JSONObject bad = signed(options, "approve", bioDraft, otherKey);
        rejects(403, () -> call("verify/biometric", admin, bad), "signature from a different key rejected");
        rejects(403, () -> call("verify/biometric", admin, signed(options, "approve", bioDraft, signer)), "challenge replay rejected");
        JSONObject valid = call("verify/options", admin, obj("kind", "approve", "payload", bioDraft, "keyId", keyId));
        String signedProof = call("verify/biometric", admin, signed(valid, "approve", bioDraft, signer)).getString("proof");
        assertThat(call("pass/issue", admin, obj("proof", signedProof, "payload", bioDraft)).getJSONObject("pass").getString("approvalMethod").equals("biometria"), "signed P-256 challenge authorizes bound operation");
        rejects(403, () -> call("admin/settings", admin, obj("proof", signedProof, "payload", settings)), "proof cannot cross operations");
        settings.put("manual", true).put("requireBiometric", false).put("attempts", 3);
        secure("admin/settings", "settings", admin, ADMIN, settings);
        for (int i = 0; i < 3; i++) rejects(403, () -> login("coord", "incorrect"), "incorrect password rejected " + (i + 1));
        rejects(429, () -> login("coord", PERSONAL), "lock persists after repeated failures");
        assertThat(call("audit/export", admin, obj()).getString("csv").contains("Retorno confirmado"), "audit export includes movements");
        rejects(403, () -> call("audit/export", teacher, obj()), "teacher cannot export school audit");
        secure("admin/staff-state", "staff-state", admin, ADMIN, obj("id", gateId, "active", false));
        rejects(401, () -> call("state", gate, obj()), "suspension invalidates existing session");
        store.unavailable = true;
        rejects(503, () -> call("admin/class", admin, obj("name", "Turma sem gravação", "shift", "Manhã")), "persistence failure is surfaced");
        store.unavailable = false;
        assertThat(call("state", admin, obj()).getJSONArray("classes").length() == classes.length(), "failed write does not alter state");
        engine = new PasseEngine(store, BOOT, () -> now);
        rejects(401, () -> call("state", admin, obj()), "restart expires old sessions");
        String reopened = login("admin", ADMIN);
        assertThat(call("state", reopened, obj()).getJSONArray("students").length() == 3, "persisted registrations survive restart");
        System.out.println(checks + " verificações passaram.");
        SchoolFlowChecks.main(args);
    }

    private static String enroll(String token, String password, KeyPair key) throws Exception {
        JSONObject options = call("keys/options", token, obj("password", password, "publicKey", PasseEngine.encode(key.getPublic().getEncoded())));
        JSONObject request = obj("id", options.getString("id"), "signature", sign(options.getString("message"), key));
        String keyId = call("keys/register", token, request).getString("keyId");
        rejects(403, () -> call("keys/register", token, request), "key enrollment challenge is one use");
        return keyId;
    }
    private static JSONObject signed(JSONObject options, String kind, JSONObject payload, KeyPair key) throws Exception {
        return obj("id", options.getString("id"), "kind", kind, "payload", payload, "signature", sign(options.getString("message"), key));
    }
    private static String sign(String value, KeyPair key) throws Exception {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(key.getPrivate());
        signer.update(value.getBytes(StandardCharsets.UTF_8));
        return PasseEngine.encode(signer.sign());
    }
    private static JSONObject confirm(String token, JSONObject pass, String method, String value, String direction, boolean guardian) {
        return call("gate/confirm", token, obj("passId", pass.getString("id"), "method", method, "value", value, "direction", direction,
                "guardianConfirmed", guardian)).getJSONObject("pass");
    }
    private static JSONObject tryIssue(String token, JSONObject payload, String proof) {
        try { return call("pass/issue", token, obj("payload", payload, "proof", proof)); }
        catch (PasseEngine.ApiError error) { return obj("status", error.status); }
    }
    private static JSONObject draft(String id, String type) { return obj("studentId", id, "type", type, "minutes", 10, "priority", false); }
    private static void addStudent(String token, String name, String enrollment, String classroom) {
        call("admin/student", token, obj("name", name, "enrollment", enrollment, "classId", classroom, "active", true));
    }
    private static String staff(String admin, String username, String role) throws Exception {
        secure("admin/staff", "staff", admin, ADMIN, obj("name", "Teste " + username, "username", username, "role", role, "password", INITIAL));
        String token = login(username, INITIAL);
        rejects(403, () -> call("state", token, obj()), "temporary password restricted for " + role);
        call("password/change", token, obj("oldPassword", INITIAL, "newPassword", PERSONAL));
        return token;
    }
    private static String login(String name, String password) { return call("login", null, obj("username", name, "password", password)).getString("token"); }
    private static String passwordProof(String kind, String token, String password, JSONObject payload) {
        return call("verify/password", token, obj("kind", kind, "payload", payload, "password", password)).getString("proof");
    }
    private static JSONObject secure(String route, String kind, String token, String password, JSONObject payload) {
        return call(route, token, obj("payload", payload, "proof", passwordProof(kind, token, password, payload)));
    }
    private static JSONObject call(String route, String token, JSONObject data) { return engine.call(route, token, data, "teste"); }
    private static JSONObject locate(JSONArray list, String key, String value) {
        for (int i = 0; i < list.length(); i++) if (list.getJSONObject(i).getString(key).equals(value)) return list.getJSONObject(i);
        throw new AssertionError("missing " + value);
    }
    private static void rejects(int status, Callable<?> call, String label) throws Exception {
        try { call.call(); }
        catch (PasseEngine.ApiError error) {
            assertThat(error.status == status, label + " [" + error.status + "]");
            return;
        }
        throw new AssertionError(label + " should have been rejected");
    }
    private static void assertThat(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
        System.out.println("OK " + label);
    }
}
