package br.com.passeescolar.core;

import org.json.JSONArray;
import org.json.JSONObject;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** The same validation API runs on the phone or on the school's HTTPS server. */
public final class PasseEngine {
    public interface Store {
        String load() throws IOException;
        void save(String data) throws IOException;
    }

    public static final class ApiError extends RuntimeException {
        public final int status;
        final boolean keepChanges;
        public ApiError(int status, String message) { this(status, message, false); }
        ApiError(int status, String message, boolean keepChanges) {
            super(message);
            this.status = status;
            this.keepChanges = keepChanges;
        }
    }

    public static final String APP_NAME = "Programação Orientada a Dejetos 💩";
    public static final String SCHOOL = APP_NAME;
    public static final String TEST_USERNAME = "adm";
    public static final List<String> CLASS_SHIFTS = List.of("Manhã", "Tarde", "Noite", "Integral", "A definir");
    public static final long BATHROOM_MINIMUM = 5 * 60_000L;
    private static final String TEST_TEACHER_USERNAME = "professor-teste";
    private static final Pattern GRADE_CLASS = Pattern.compile("^([1-9])\\s*[º°]?\\s*(?:ANO\\s*)?([A-D])$");
    private static final long MINUTE = 60_000L;
    private static final Set<String> OPEN = Set.of("awaiting_teacher", "pending", "approved", "out");
    private static final Set<String> ROLES = Set.of("admin", "coord", "teacher", "gate");
    private static final Set<String> SECURED = Set.of("approve", "resolve", "cancel", "staff", "staff-state", "staff-reset", "settings", "card", "retention", "student-approve", "key-revoke");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final byte[] DUMMY_SALT = new byte[16];

    private JSONObject state;
    private final Store store;
    private final String setupCode;
    private final boolean localTest;
    private final java.util.function.LongSupplier clock;
    private final Map<String, Session> sessions = new HashMap<>();
    private final Map<String, Ticket> challenges = new HashMap<>();
    private final Map<String, Ticket> proofs = new HashMap<>();
    private final Map<String, Ticket> cardLinks = new HashMap<>();
    private final Map<String, Rate> rates = new HashMap<>();

    private static final class Session {
        final String digest;
        final String user;
        final long expires;
        long seen;
        Session(String digest, String user, long now) {
            this.digest = digest; this.user = user; this.seen = now; this.expires = now + 12 * 60 * MINUTE;
        }
    }
    private static final class Ticket {
        final String session;
        final String purpose;
        final String binding;
        final String key;
        final String message;
        final long until;
        Ticket(String session, String purpose, String binding, String key, String message, long until) {
            this.session = session; this.purpose = purpose; this.binding = binding;
            this.key = key; this.message = message; this.until = until;
        }
    }
    private static final class Rate {
        final long until;
        int attempts;
        Rate(long until) { this.until = until; }
    }

    public PasseEngine(Store store, String setupCode) throws IOException {
        this(store, setupCode, System::currentTimeMillis);
    }

    public PasseEngine(Store store, String setupCode, java.util.function.LongSupplier clock) throws IOException {
        this(store, setupCode, clock, null);
    }

    public static PasseEngine forLocalTest(Store store, String password) throws IOException {
        return new PasseEngine(store, null, System::currentTimeMillis, Objects.requireNonNull(password));
    }

    private PasseEngine(Store store, String setupCode, java.util.function.LongSupplier clock, String testPassword) throws IOException {
        this.clock = clock;
        this.store = store;
        this.setupCode = setupCode;
        this.localTest = testPassword != null;
        String saved = store.load();
        if (saved == null) {
            state = obj("schema", 1, "settings", defaults(), "users", new JSONArray(),
                    "classes", new JSONArray(), "students", new JSONArray(), "passes", new JSONArray(), "audit", new JSONArray());
        } else {
            state = new JSONObject(saved);
            if (state.optInt("schema") != 1) throw new IOException("Formato de dados incompatível.");
            for (String list : List.of("users", "classes", "students", "passes", "audit")) state.getJSONArray(list);
            state.getJSONObject("settings");
        }
        String original = state.toString();
        settings().put("school", SCHOOL);
        if (!state.optBoolean("defaultClassesSeeded")) {
            String teacherId = localTest && saved == null ? createTestProfiles(testPassword) : "";
            seedDefaultClasses(teacherId);
            state.put("defaultClassesSeeded", true);
        }
        String updated = state.toString();
        if (!updated.equals(original)) store.save(updated);
    }

    private String createTestProfiles(String password) throws IOException {
        try {
            JSONObject admin = newUser(TEST_USERNAME, "ADM de teste", "admin", password, false);
            JSONObject teacher = newUser(TEST_TEACHER_USERNAME, "Professor de teste", "teacher", password, false);
            rows("users").put(admin).put(teacher);
            return teacher.getString("id");
        } catch (Exception error) {
            throw new IOException("Não foi possível criar as contas de teste.", error);
        }
    }

    private void seedDefaultClasses(String teacherId) {
        JSONArray classes = rows("classes");
        Set<String> existing = new HashSet<>();
        for (JSONObject classroom : list(classes)) {
            String name = classroom.getString("name").trim().toUpperCase(Locale.ROOT);
            var grade = GRADE_CLASS.matcher(name);
            existing.add(grade.matches() ? grade.group(1) + grade.group(2) : name);
        }
        List<String> presets = new ArrayList<>();
        for (int grade : new int[] {6, 7, 8, 9, 1, 2, 3}) {
            for (char section : new char[] {'A', 'B', 'C', 'D'}) presets.add("" + grade + section);
        }
        presets.addAll(List.of("DS", "FDA", "FDB"));
        for (String name : presets) {
            if (!existing.contains(name)) {
                classes.put(obj("id", uuid(), "name", name, "shift", "A definir", "teacherId", teacherId));
            }
        }
    }

    public synchronized boolean initialized() { return rows("users").length() > 0; }

    public synchronized JSONObject call(String route, String token, JSONObject input, String client) {
        long now = clock.getAsLong();
        expireMemory(now);
        rate("client:" + client, 240, now);
        String original = state.toString();
        try {
            JSONObject result = dispatch(route, token, input, client, now);
            saveIfChanged(original);
            return new JSONObject(result.toString());
        } catch (ApiError error) {
            if (error.keepChanges) saveIfChanged(original);
            else state = new JSONObject(original);
            throw error;
        } catch (org.json.JSONException error) {
            state = new JSONObject(original);
            throw new ApiError(400, "Dados incompletos ou inválidos.");
        } catch (Exception error) {
            state = new JSONObject(original);
            throw new ApiError(500, "Não foi possível concluir a operação.");
        }
    }

    private void saveIfChanged(String previous) {
        String updated = state.toString();
        if (updated.equals(previous)) return;
        try {
            store.save(updated);
        } catch (IOException error) {
            state = new JSONObject(previous);
            throw new ApiError(503, "Falha ao gravar os dados. Verifique o armazenamento e tente novamente.");
        }
    }

    private JSONObject dispatch(String route, String token, JSONObject input, String client, long now) throws Exception {
        switch (route) {
            case "boot": return obj("initialized", initialized(), "school", settings().getString("school"), "setupCodeRequired", setupCode != null);
            case "setup": return setup(input, now);
            case "student/options": return studentOptions();
            case "student/request": return studentRequest(input, client, now);
            case "student/status": return studentStatus(input, now);
            case "student/cancel": return studentCancel(input, now);
            case "login": return login(input, client, now);
            default: break;
        }
        Session session = authenticate(token, now);
        JSONObject user = byId(rows("users"), session.user, "Profissional");
        if (route.equals("logout")) { sessions.remove(session.digest); return ok(); }
        if (route.equals("password/change")) return changePassword(session, user, input, now);
        if (user.optBoolean("changePassword")) throw new ApiError(403, "Crie sua senha pessoal para continuar.");
        switch (route) {
            case "state": return view(user, now);
            case "keys/options": return keyOptions(session, user, input, now);
            case "keys/register": return keyRegister(session, user, input, now);
            case "verify/options": return verifyOptions(session, user, input, now);
            case "verify/biometric": return verifyBiometric(session, user, input, now);
            case "verify/password": return verifyPassword(session, user, input, now);
            case "pass/issue": return issue(session, user, input, now);
            case "pass/student-approve": return studentApprove(session, user, input, now);
            case "admin/key-revoke": return revokeKey(session, user, input, now);
            case "pass/resolve": return resolve(session, user, input, now);
            case "pass/cancel": return cancel(session, user, input, now);
            case "gate/lookup": return obj("pass", locatePass(user, input, now));
            case "gate/confirm": return confirmGate(user, input, now);
            case "student/confirm": return confirmStudent(user, input, now);
            case "admin/staff": return addStaff(session, user, input, now);
            case "admin/staff-state": return staffState(session, user, input, now);
            case "admin/staff-reset": return staffReset(session, user, input, now);
            case "admin/class": return editClass(user, input, now);
            case "admin/student": return editStudent(user, input, now);
            case "admin/settings": return editSettings(session, user, input, now);
            case "admin/retention": return retention(session, user, input, now);
            case "card/prepare": return prepareCard(session, user, input, now);
            case "card/finish": return finishCard(session, user, input, now);
            case "audit/export": return exportAudit(user);
            default: throw new ApiError(404, "Operação desconhecida.");
        }
    }

    private JSONObject studentOptions() {
        JSONArray classes = new JSONArray();
        JSONArray teachers = new JSONArray();
        for (JSONObject c : list(rows("classes"))) classes.put(obj("id", c.getString("id"), "name", c.getString("name")));
        for (JSONObject u : list(rows("users"))) {
            if (u.optBoolean("active") && u.getString("role").equals("teacher")) {
                teachers.put(obj("id", u.getString("id"), "name", u.getString("name"), "biometricReady", u.getJSONArray("keys").length() > 0));
            }
        }
        return obj("school", SCHOOL, "initialized", initialized(), "classes", classes, "teachers", teachers);
    }

    private JSONObject studentRequest(JSONObject input, String client, long now) {
        if (!initialized()) throw new ApiError(409, "A administração precisa ativar o primeiro ADM.");
        rate("student-request:" + client, 10, now);
        String access = guestAccess(input);
        String name = field(input, "name", 3, 90, "Nome completo");
        String enrollment = field(input, "enrollment", 2, 35, "Matrícula");
        JSONObject student = find(rows("students"), "enrollment", enrollment);
        if (student == null || !student.optBoolean("active") || !student.getString("name").trim().equalsIgnoreCase(name) ||
                !student.getString("classId").equals(input.optString("classId"))) {
            throw new ApiError(403, "Confira nome completo, matrícula e turma com a administração.");
        }
        JSONObject teacher = byId(rows("users"), input.optString("teacherId"), "Professor");
        if (!teacher.optBoolean("active") || !teacher.getString("role").equals("teacher")) throw new ApiError(403, "Selecione um professor ativo.");
        expirePasses(now);
        JSONObject existing = find(rows("passes"), "guestHash", digest(access));
        if (existing != null) {
            if (!existing.getString("studentId").equals(student.getString("id")) || !existing.optString("assignedTeacher").equals(teacher.getString("id"))) {
                throw new ApiError(409, "Esta ficha já foi enviada com outros dados.");
            }
            return studentResult(existing, now);
        }
        if (openPass(student.getString("id")) != null) throw new ApiError(409, "O aluno já tem uma solicitação em andamento.");
        JSONObject pass = obj("id", uuid(), "studentId", student.getString("id"), "classId", student.getString("classId"),
                "type", "bathroom", "minutes", Math.max(5, settings().getInt("duration")), "priority", false, "guardian", "", "reference", "",
                "status", "awaiting_teacher", "code", "", "requestedAt", now, "expiresAt", now + 10 * MINUTE,
                "issuer", teacher.getString("name"), "approvalMethod", "aguardando biometria", "createdBy", teacher.getString("id"),
                "assignedTeacher", teacher.getString("id"), "guestHash", digest(access));
        rows("passes").put(pass);
        audit(obj("name", "Estudante"), "Biometria solicitada ao professor", detail(pass, teacher.getString("name")), now);
        return studentResult(pass, now);
    }

    private static String guestAccess(JSONObject input) {
        String access = input.optString("accessToken");
        if (!access.matches("[A-Za-z0-9_-]{43}")) throw new ApiError(403, "Ficha de acompanhamento inválida.");
        return access;
    }

    private JSONObject guestPass(JSONObject input) {
        JSONObject pass = find(rows("passes"), "guestHash", digest(guestAccess(input)));
        if (pass == null || !input.optString("requestId", pass.getString("id")).equals(pass.getString("id"))) {
            throw new ApiError(403, "Ficha de acompanhamento inválida.");
        }
        return pass;
    }

    private JSONObject studentResult(JSONObject pass, long now) {
        return obj("pass", publicPass(pass), "serverTime", now, "minimumMinutes", 5);
    }

    private JSONObject studentStatus(JSONObject input, long now) {
        expirePasses(now);
        return studentResult(guestPass(input), now);
    }

    private JSONObject studentCancel(JSONObject input, long now) {
        expirePasses(now);
        JSONObject pass = guestPass(input);
        if (!Set.of("awaiting_teacher", "approved").contains(pass.getString("status"))) throw new ApiError(409, "A ficha já foi validada ou encerrada.");
        pass.put("status", "cancelled");
        audit(obj("name", "Estudante"), "Ficha cancelada", detail(pass, "acompanhamento"), now);
        return studentResult(pass, now);
    }

    private JSONObject studentApprove(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "teacher");
        expirePasses(now);
        JSONObject pass = byId(rows("passes"), input.getJSONObject("payload").optString("id"), "Solicitação");
        if (!user.getString("id").equals(pass.optString("assignedTeacher"))) throw new ApiError(403, "Esta ficha foi enviada a outro professor.");
        if (!pass.getString("status").equals("awaiting_teacher")) throw new ApiError(409, "A ficha já foi decidida ou expirou.");
        activeStudent(pass.getString("studentId"));
        capacity(pass.getString("classId"), "bathroom", false);
        String method = proof(session, "student-approve", input, now);
        pass.put("status", "approved").put("code", uniqueCode()).put("approvedAt", now)
                .put("expiresAt", now + settings().getInt("validity") * MINUTE).put("approvalMethod", method);
        audit(user, "Ficha autorizada por biometria", detail(pass, method), now);
        return obj("pass", publicPass(pass));
    }

    private JSONObject revokeKey(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin");
        JSONObject payload = input.getJSONObject("payload");
        JSONObject target = byId(rows("users"), payload.optString("userId"), "Professor");
        String keyId = field(payload, "keyId", 10, 100, "Vínculo biométrico");
        JSONArray kept = new JSONArray();
        boolean found = false;
        for (JSONObject key : list(target.getJSONArray("keys"))) {
            if (key.getString("id").equals(keyId)) found = true;
            else kept.put(key);
        }
        if (!found) throw new ApiError(404, "Vínculo já revogado.");
        if (target.getString("id").equals(user.getString("id")) && kept.length() == 0 && settings().optBoolean("requireBiometric")) {
            throw new ApiError(409, "Cadastre outra chave do ADM antes de revogar a última.");
        }
        proof(session, "key-revoke", input, now);
        target.put("keys", kept);
        revokeSessions(target.getString("id"));
        audit(user, "Vínculo biométrico revogado", target.getString("name"), now);
        return ok();
    }

    private boolean canSeePass(JSONObject user, JSONObject pass) {
        return canSeeClass(user, pass.getString("classId")) || user.getString("id").equals(pass.optString("assignedTeacher"));
    }

    private boolean canSeeStudent(JSONObject user, JSONObject student) {
        if (canSeeClass(user, student.getString("classId"))) return true;
        for (JSONObject pass : list(rows("passes"))) {
            if (pass.getString("studentId").equals(student.getString("id")) && user.getString("id").equals(pass.optString("assignedTeacher"))) return true;
        }
        return false;
    }

    private JSONObject setup(JSONObject input, long now) throws Exception {
        if (initialized()) throw new ApiError(409, "O primeiro ADM já foi ativado.");
        if (setupCode != null && !constantEquals(setupCode, input.optString("setupCode"))) throw new ApiError(403, "Código inicial inválido.");
        String school = SCHOOL;
        String username = username(input);
        String name = field(input, "name", 3, 80, "Nome do administrador");
        String password = newPassword(input, "password");
        JSONObject user = newUser(username, name, "admin", password, false);
        settings().put("school", school);
        rows("users").put(user);
        audit(user, "Primeiro ADM ativado", school, now);
        return ok();
    }

    private JSONObject login(JSONObject input, String client, long now) throws Exception {
        if (!initialized()) throw new ApiError(409, "A administração precisa ativar o primeiro ADM.");
        rate("login:" + client, 12, now);
        String name = username(input);
        String password = passwordInput(input, "password");
        if (localTest && name.equals(TEST_USERNAME) && input.optString("access").equals("teacher")) name = TEST_TEACHER_USERNAME;
        JSONObject user = find(rows("users"), "username", name);
        if (user == null || !user.optBoolean("active")) {
            derive(password, DUMMY_SALT);
            throw new ApiError(403, "Usuário ou senha inválidos.");
        }
        checkPassword(user, password, now);
        String token = randomToken(32);
        String digest = digest(token);
        sessions.put(digest, new Session(digest, user.getString("id"), now));
        return obj("token", token, "user", publicUser(user));
    }

    private Session authenticate(String token, long now) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw sessionExpired();
        Session session = sessions.get(digest(token));
        if (session == null || session.expires <= now || now - session.seen >= settings().getInt("idle") * MINUTE) {
            if (session != null) sessions.remove(session.digest);
            throw sessionExpired();
        }
        JSONObject user = find(rows("users"), "id", session.user);
        if (user == null || !user.optBoolean("active")) {
            sessions.remove(session.digest);
            throw sessionExpired();
        }
        session.seen = now;
        return session;
    }

    private JSONObject changePassword(Session session, JSONObject user, JSONObject input, long now) throws Exception {
        String before = passwordInput(input, "oldPassword");
        String after = newPassword(input, "newPassword");
        if (constantEquals(before, after)) throw new ApiError(400, "Escolha uma senha diferente da atual.");
        checkPassword(user, before, now);
        setPassword(user, after);
        user.put("changePassword", false);
        audit(user, "Senha pessoal atualizada", user.getString("name"), now);
        sessions.values().removeIf(s -> s.user.equals(session.user) && !s.digest.equals(session.digest));
        return obj("user", publicUser(user));
    }

    private JSONObject keyOptions(Session session, JSONObject user, JSONObject input, long now) throws Exception {
        rate("keys:" + session.user, 6, now);
        String encoded = field(input, "publicKey", 50, 260, "Chave do aparelho");
        PublicKey key = publicKey(encoded);
        String canonical = encode(key.getEncoded());
        checkPassword(user, passwordInput(input, "password"), now);
        String id = randomToken(24);
        String message = "passe-android/enroll/1/" + id + "/" + session.user + "/" + digest(canonical);
        challenges.put(id, new Ticket(session.digest, "enroll", digest(canonical), canonical, message, now + 2 * MINUTE));
        return obj("id", id, "message", message);
    }

    private JSONObject keyRegister(Session session, JSONObject user, JSONObject input, long now) throws Exception {
        Ticket challenge = consume(challenges, input.optString("id"), session, "enroll", now);
        verifySignature(challenge, input);
        JSONArray keys = user.getJSONArray("keys");
        if (find(keys, "id", challenge.binding) == null) {
            if (keys.length() >= 5) throw new ApiError(409, "Limite de cinco chaves. Solicite à administração a revogação das antigas.");
            keys.put(obj("id", challenge.binding, "publicKey", challenge.key, "registeredAt", now));
            audit(user, "Biometria cadastrada", "Chave do aparelho vinculada ao perfil", now);
        }
        return obj("keyId", challenge.binding);
    }

    private JSONObject verifyOptions(Session session, JSONObject user, JSONObject input, long now) {
        rate("biometric:" + session.user, 20, now);
        String kind = securedKind(input);
        String binding = binding(input.getJSONObject("payload"));
        JSONObject key = find(user.getJSONArray("keys"), "id", input.optString("keyId"));
        if (key == null) throw new ApiError(409, "Cadastre a biometria deste aparelho em Segurança.");
        String id = randomToken(24);
        String message = "passe-android/confirm/1/" + id + "/" + session.user + "/" + kind + "/" + binding;
        challenges.put(id, new Ticket(session.digest, kind, binding, key.getString("publicKey"), message, now + 2 * MINUTE));
        return obj("id", id, "message", message);
    }

    private JSONObject verifyBiometric(Session session, JSONObject user, JSONObject input, long now) throws Exception {
        String kind = securedKind(input);
        Ticket challenge = consume(challenges, input.optString("id"), session, kind, now);
        if (find(user.getJSONArray("keys"), "id", digest(challenge.key)) == null) throw new ApiError(403, "Chave do aparelho revogada.");
        if (!challenge.binding.equals(binding(input.getJSONObject("payload")))) throw new ApiError(403, "A operação mudou. Confirme novamente.");
        verifySignature(challenge, input);
        return makeProof(session, kind, challenge.binding, "biometria", now);
    }

    private JSONObject verifyPassword(Session session, JSONObject user, JSONObject input, long now) throws Exception {
        String kind = securedKind(input);
        if (kind.equals("student-approve") || settings().getBoolean("requireBiometric") && Set.of("approve", "resolve").contains(kind)) {
            throw new ApiError(403, "A escola exige biometria para esta autorização.");
        }
        rate("password:" + session.user, 12, now);
        checkPassword(user, passwordInput(input, "password"), now);
        return makeProof(session, kind, binding(input.getJSONObject("payload")), "senha pessoal", now);
    }

    private JSONObject makeProof(Session session, String kind, String binding, String method, long now) {
        String proof = randomToken(32);
        proofs.put(digest(proof), new Ticket(session.digest, kind, binding, method, "", now + MINUTE));
        return obj("proof", proof);
    }

    private String proof(Session session, String kind, JSONObject input, long now) {
        Ticket ticket = consume(proofs, digest(input.optString("proof")), session, kind, now);
        if (!ticket.binding.equals(binding(input.getJSONObject("payload")))) throw new ApiError(403, "A operação mudou. Confirme novamente.");
        if ((kind.equals("student-approve") || settings().getBoolean("requireBiometric") && Set.of("approve", "resolve").contains(kind)) && !ticket.key.equals("biometria")) {
            throw new ApiError(403, "A escola exige biometria para esta autorização.");
        }
        return ticket.key;
    }

    private Ticket consume(Map<String, Ticket> tickets, String id, Session session, String purpose, long now) {
        Ticket ticket = tickets.get(id);
        if (ticket == null || ticket.until <= now || !ticket.session.equals(session.digest) || !ticket.purpose.equals(purpose)) {
            throw new ApiError(403, "Confirmação inválida ou expirada. Tente novamente.");
        }
        tickets.remove(id);
        return ticket;
    }

    private JSONObject issue(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin", "coord", "teacher");
        JSONObject payload = input.getJSONObject("payload");
        JSONObject student = activeStudent(payload.optString("studentId"));
        checkClass(user, student.getString("classId"));
        String type = choice(payload, "type", Set.of("bathroom", "office", "exit"), "Destino");
        int minutes = number(payload, "minutes", 3, 120, "Tempo previsto");
        if (type.equals("bathroom") && minutes < 5) throw new ApiError(400, "O banheiro exige previsão de ao menos cinco minutos.");
        boolean priority = payload.optBoolean("priority");
        String guardian = "";
        String reference = "";
        if (type.equals("exit")) {
            guardian = field(payload, "guardian", 3, 100, "Responsável");
            reference = field(payload, "reference", 3, 100, "Referência da autorização");
        }
        expirePasses(now);
        if (openPass(student.getString("id")) != null) throw new ApiError(409, "O aluno já tem uma passagem em aberto.");
        String method = proof(session, "approve", input, now);
        String status = type.equals("exit") && user.getString("role").equals("teacher") ? "pending" : "approved";
        if (status.equals("approved")) capacity(student.getString("classId"), type, priority);
        JSONObject pass = obj("id", uuid(), "studentId", student.getString("id"), "classId", student.getString("classId"),
                "type", type, "minutes", minutes, "priority", priority, "guardian", guardian, "reference", reference,
                "status", status, "code", status.equals("pending") ? "" : uniqueCode(), "requestedAt", now,
                "expiresAt", status.equals("pending") ? 0 : now + settings().getInt("validity") * MINUTE,
                "issuer", user.getString("name"), "approvalMethod", method, "createdBy", user.getString("id"));
        rows("passes").put(pass);
        audit(user, status.equals("pending") ? "Saída encaminhada à coordenação" : "Passagem autorizada", detail(pass, method), now);
        return obj("pass", publicPass(pass));
    }

    private JSONObject resolve(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin", "coord");
        JSONObject payload = input.getJSONObject("payload");
        JSONObject pass = byId(rows("passes"), payload.optString("id"), "Passagem");
        if (!pass.getString("status").equals("pending")) throw new ApiError(409, "A solicitação já foi decidida.");
        boolean approved = payload.getBoolean("approve");
        String method = proof(session, "resolve", input, now);
        expirePasses(now);
        if (approved) {
            activeStudent(pass.getString("studentId"));
            capacity(pass.getString("classId"), "exit", pass.optBoolean("priority"));
            pass.put("status", "approved").put("code", uniqueCode()).put("expiresAt", now + settings().getInt("validity") * MINUTE)
                    .put("approvalMethod", method).put("coordinator", user.getString("name"));
        } else pass.put("status", "rejected");
        audit(user, approved ? "Saída aprovada pela coordenação" : "Saída recusada", detail(pass, method), now);
        return obj("pass", publicPass(pass));
    }

    private JSONObject cancel(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin", "coord", "teacher");
        JSONObject pass = byId(rows("passes"), input.getJSONObject("payload").optString("id"), "Passagem");
        if (!user.getString("id").equals(pass.optString("assignedTeacher"))) checkClass(user, pass.getString("classId"));
        expirePasses(now);
        if (!Set.of("awaiting_teacher", "pending", "approved").contains(pass.getString("status"))) throw new ApiError(409, "A passagem não pode mais ser cancelada.");
        String method = proof(session, "cancel", input, now);
        pass.put("status", "cancelled");
        audit(user, "Passagem cancelada", detail(pass, method), now);
        return ok();
    }

    private JSONObject locatePass(JSONObject user, JSONObject input, long now) {
        return publicPass(activePass(user, input, now));
    }

    private JSONObject activePass(JSONObject user, JSONObject input, long now) {
        expirePasses(now);
        String method = choice(input, "method", Set.of("code", "nfc"), "Método de confirmação");
        String value = field(input, "value", 5, 100, "Código ou cartão");
        JSONObject pass;
        if (method.equals("code")) {
            if (!settings().getBoolean("manual")) throw new ApiError(403, "A escola desativou a confirmação por código.");
            pass = find(rows("passes"), "code", value.toUpperCase(Locale.ROOT));
        } else {
            if (!value.matches("passe:v1:[A-Za-z0-9_-]{43}")) throw new ApiError(400, "Este cartão não tem um identificador de " + APP_NAME + ".");
            JSONObject student = find(rows("students"), "cardHash", digest(value));
            pass = student == null || !student.optBoolean("active") ? null : openPass(student.getString("id"));
        }
        if (pass == null || !Set.of("approved", "out").contains(pass.getString("status"))) {
            throw new ApiError(404, "Nenhuma passagem ativa para este código ou cartão.", true);
        }
        checkClass(user, pass.getString("classId"));
        if (pass.getString("type").equals("exit")) requireRole(user, "admin", "coord", "gate");
        return pass;
    }

    private JSONObject confirmGate(JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin", "coord", "gate");
        JSONObject pass = activePass(user, input, now);
        return movePass(user, pass, input, now, input.getString("method").equals("nfc") ? "NFC" : "código");
    }

    private JSONObject confirmStudent(JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin", "coord", "gate");
        expirePasses(now);
        JSONObject pass = guestPass(input);
        if (!Set.of("approved", "out").contains(pass.getString("status"))) throw new ApiError(409, "A ficha ainda não foi autorizada ou já foi encerrada.");
        movePass(user, pass, input, now, "equipe de apoio");
        return studentResult(pass, now);
    }

    private JSONObject movePass(JSONObject user, JSONObject pass, JSONObject input, long now, String method) {
        String direction = choice(input, "direction", Set.of("out", "return"), "Movimentação");
        if (!pass.getString("id").equals(input.optString("passId")) ||
                !pass.getString("status").equals(direction.equals("out") ? "approved" : "out")) {
            throw new ApiError(409, "A passagem já foi atualizada. Consulte o código ou cartão novamente.");
        }
        boolean exit = pass.getString("type").equals("exit");
        if (exit && !input.optBoolean("guardianConfirmed")) throw new ApiError(400, "Confira o responsável e a autorização de saída.");
        if (direction.equals("return") && now < pass.optLong("unlockAt")) {
            throw new ApiError(409, "A conclusão fica disponível cinco minutos após a validação da saída.");
        }
        if (direction.equals("out")) {
            pass.put("status", exit ? "closed" : "out").put("departedAt", now);
            if (pass.getString("type").equals("bathroom")) pass.put("unlockAt", now + BATHROOM_MINIMUM);
            if (!exit) pass.put("returnAt", now + pass.getInt("minutes") * MINUTE);
        } else pass.put("status", "returned").put("returnedAt", now);
        audit(user, direction.equals("out") ? "Saída confirmada" : "Retorno confirmado", detail(pass, method), now);
        return obj("pass", publicPass(pass));
    }

    private JSONObject addStaff(Session session, JSONObject user, JSONObject input, long now) throws Exception {
        requireRole(user, "admin");
        JSONObject payload = input.getJSONObject("payload");
        String name = field(payload, "name", 3, 80, "Nome");
        String username = username(payload);
        String role = choice(payload, "role", ROLES, "Perfil");
        String password = newPassword(payload, "password");
        if (find(rows("users"), "username", username) != null) throw new ApiError(409, "Usuário já cadastrado.");
        proof(session, "staff", input, now);
        rows("users").put(newUser(username, name, role, password, true));
        audit(user, "Profissional cadastrado", name + " · " + role, now);
        return ok();
    }

    private JSONObject staffState(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin");
        JSONObject payload = input.getJSONObject("payload");
        JSONObject target = byId(rows("users"), payload.optString("id"), "Profissional");
        if (target.getString("id").equals(session.user)) throw new ApiError(400, "Seu próprio acesso precisa permanecer ativo.");
        proof(session, "staff-state", input, now);
        boolean active = payload.getBoolean("active");
        target.put("active", active);
        if (!active) revokeSessions(target.getString("id"));
        audit(user, active ? "Acesso reativado" : "Acesso suspenso", target.getString("name"), now);
        return ok();
    }

    private JSONObject staffReset(Session session, JSONObject user, JSONObject input, long now) throws Exception {
        requireRole(user, "admin");
        JSONObject payload = input.getJSONObject("payload");
        JSONObject target = byId(rows("users"), payload.optString("id"), "Profissional");
        if (target.getString("id").equals(session.user)) throw new ApiError(400, "Use Segurança para trocar sua senha.");
        String password = newPassword(payload, "password");
        proof(session, "staff-reset", input, now);
        setPassword(target, password);
        target.put("changePassword", true).put("keys", new JSONArray());
        revokeSessions(target.getString("id"));
        audit(user, "Acesso redefinido", target.getString("name") + " · sessões e chaves revogadas", now);
        return ok();
    }

    private JSONObject editClass(JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin", "coord");
        String id = input.optString("id");
        String name = field(input, "name", 2, 55, "Turma");
        String shift = choice(input, "shift", CLASS_SHIFTS, "Turno");
        String teacherId = input.optString("teacherId");
        if (!teacherId.isEmpty()) {
            JSONObject teacher = byId(rows("users"), teacherId, "Professor");
            if (!teacher.optBoolean("active") || !teacher.getString("role").equals("teacher")) throw new ApiError(400, "Selecione um professor ativo.");
        }
        JSONObject duplicate = find(rows("classes"), "name", name);
        if (duplicate != null && !duplicate.getString("id").equals(id)) throw new ApiError(409, "Turma já cadastrada.");
        JSONObject classroom = id.isEmpty() ? obj("id", uuid()) : byId(rows("classes"), id, "Turma");
        classroom.put("name", name).put("shift", shift).put("teacherId", teacherId);
        if (id.isEmpty()) rows("classes").put(classroom);
        audit(user, id.isEmpty() ? "Turma cadastrada" : "Turma editada", name, now);
        return ok();
    }

    private JSONObject editStudent(JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin", "coord");
        String id = input.optString("id");
        String name = field(input, "name", 3, 90, "Aluno");
        String enrollment = field(input, "enrollment", 2, 35, "Matrícula");
        JSONObject classroom = byId(rows("classes"), input.optString("classId"), "Turma");
        JSONObject duplicate = find(rows("students"), "enrollment", enrollment);
        if (duplicate != null && !duplicate.getString("id").equals(id)) throw new ApiError(409, "Matrícula já cadastrada.");
        JSONObject student = id.isEmpty() ? obj("id", uuid()) : byId(rows("students"), id, "Aluno");
        boolean active = input.optBoolean("active", true);
        String classId = classroom.getString("id");
        expirePasses(now);
        if ((!active || !classId.equals(student.optString("classId"))) && openPass(student.getString("id")) != null) {
            throw new ApiError(409, "Encerre a passagem aberta antes de alterar a turma ou desativar o aluno.");
        }
        student.put("name", name).put("enrollment", enrollment).put("classId", classId).put("active", active);
        if (id.isEmpty()) rows("students").put(student);
        audit(user, id.isEmpty() ? "Aluno cadastrado" : "Cadastro do aluno atualizado", enrollment, now);
        return ok();
    }

    private JSONObject editSettings(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin");
        JSONObject p = input.getJSONObject("payload");
        JSONObject validated = obj("school", SCHOOL,
                "validity", number(p, "validity", 1, 30, "Validade"), "duration", number(p, "duration", 3, 120, "Duração"),
                "classLimit", number(p, "classLimit", 1, 30, "Limite por turma"), "bathroomLimit", number(p, "bathroomLimit", 1, 100, "Limite do banheiro"),
                "attempts", number(p, "attempts", 3, 10, "Tentativas"), "lock", number(p, "lock", 1, 60, "Bloqueio"),
                "idle", number(p, "idle", 5, 120, "Inatividade"), "retention", number(p, "retention", 7, 365, "Retenção"),
                "manual", p.getBoolean("manual"), "requireBiometric", p.getBoolean("requireBiometric"));
        if (validated.getBoolean("requireBiometric") && user.getJSONArray("keys").length() == 0) {
            throw new ApiError(409, "Cadastre a biometria do administrador antes de torná-la obrigatória.");
        }
        proof(session, "settings", input, now);
        state.put("settings", validated);
        audit(user, "Regras de segurança atualizadas", "Parâmetros aplicados pela API", now);
        return ok();
    }

    private JSONObject retention(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin");
        proof(session, "retention", input, now);
        long cutoff = now - settings().getInt("retention") * 24L * 60 * MINUTE;
        expirePasses(now);
        JSONArray saved = new JSONArray();
        int removed = 0;
        for (JSONObject pass : list(rows("passes"))) {
            if (!OPEN.contains(pass.getString("status")) && pass.getLong("requestedAt") < cutoff) removed++;
            else saved.put(pass);
        }
        state.put("passes", saved);
        audit(user, "Retenção aplicada", removed + " passagens encerradas removidas", now);
        return obj("removed", removed);
    }

    private JSONObject prepareCard(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin", "coord");
        JSONObject p = input.getJSONObject("payload");
        JSONObject student = activeStudent(p.optString("studentId"));
        proof(session, "card", input, now);
        if (p.optBoolean("revoke")) {
            student.remove("cardHash");
            audit(user, "Cartão NFC revogado", student.getString("enrollment"), now);
            return ok();
        }
        String tag = "passe:v1:" + randomToken(32);
        String ticket = randomToken(24);
        cardLinks.put(ticket, new Ticket(session.digest, "card", student.getString("id"), digest(tag), "", now + 2 * MINUTE));
        return obj("tag", tag, "ticket", ticket);
    }

    private JSONObject finishCard(Session session, JSONObject user, JSONObject input, long now) {
        requireRole(user, "admin", "coord");
        String id = input.optString("ticket");
        Ticket ticket = cardLinks.get(id);
        if (ticket == null || ticket.until <= now || !ticket.session.equals(session.digest) ||
                !constantEquals(ticket.key, digest(input.optString("tag")))) throw new ApiError(403, "Vínculo expirado ou etiqueta divergente.");
        JSONObject student = activeStudent(ticket.binding);
        cardLinks.remove(id);
        student.put("cardHash", ticket.key);
        audit(user, "Cartão NFC vinculado", student.getString("enrollment"), now);
        return ok();
    }

    private JSONObject view(JSONObject user, long now) {
        expirePasses(now);
        JSONArray classes = new JSONArray();
        JSONArray students = new JSONArray();
        JSONArray passes = new JSONArray();
        JSONArray staff = new JSONArray();
        JSONArray audit = new JSONArray();
        for (JSONObject c : list(rows("classes"))) if (canSeeClass(user, c.getString("id"))) classes.put(c);
        for (JSONObject s : list(rows("students"))) {
            if (!canSeeStudent(user, s)) continue;
            students.put(obj("id", s.getString("id"), "name", s.getString("name"), "enrollment", s.getString("enrollment"),
                    "classId", s.getString("classId"), "className", byId(rows("classes"), s.getString("classId"), "Turma").getString("name"), "active", s.optBoolean("active"), "card", s.has("cardHash")));
        }
        JSONArray records = rows("passes");
        for (int i = records.length() - 1; i >= 0; i--) {
            JSONObject p = records.getJSONObject(i);
            if (canSeePass(user, p)) passes.put(publicPass(p));
        }
        if (manages(user)) {
            for (JSONObject s : list(rows("users"))) staff.put(publicUser(s));
            JSONArray entries = rows("audit");
            for (int i = entries.length() - 1; i >= Math.max(0, entries.length() - 200); i--) audit.put(entries.getJSONObject(i));
        }
        return obj("user", publicUser(user), "settings", settings(), "classes", classes, "students", students, "passes", passes, "staff", staff, "audit", audit, "serverTime", now);
    }

    private JSONObject exportAudit(JSONObject user) {
        requireRole(user, "admin", "coord");
        StringBuilder csv = new StringBuilder("\ufeffData;Profissional;Ação;Detalhe\r\n");
        for (JSONObject row : list(rows("audit"))) {
            csv.append(cell(java.time.Instant.ofEpochMilli(row.getLong("time")).toString())).append(';')
                    .append(cell(row.getString("actor"))).append(';').append(cell(row.getString("action"))).append(';')
                    .append(cell(row.getString("detail"))).append("\r\n");
        }
        return obj("csv", csv.toString());
    }

    private static String cell(String value) {
        String trimmed = value.trim();
        if (!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0) value = "'" + value;
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private JSONObject publicPass(JSONObject pass) {
        JSONObject copy = new JSONObject(pass.toString());
        copy.remove("guestHash");
        JSONObject student = byId(rows("students"), pass.getString("studentId"), "Aluno");
        JSONObject c = byId(rows("classes"), pass.getString("classId"), "Turma");
        return copy.put("student", student.getString("name")).put("enrollment", student.getString("enrollment")).put("className", c.getString("name"));
    }

    private static JSONObject publicUser(JSONObject user) {
        JSONArray keys = new JSONArray();
        for (JSONObject key : list(user.getJSONArray("keys"))) keys.put(key.getString("id"));
        return obj("id", user.getString("id"), "name", user.getString("name"), "username", user.getString("username"),
                "role", user.getString("role"), "active", user.getBoolean("active"), "changePassword", user.optBoolean("changePassword"), "keyIds", keys);
    }

    private static JSONObject newUser(String username, String name, String role, String password, boolean temporary) throws Exception {
        JSONObject user = obj("id", uuid(), "username", username, "name", name, "role", role, "active", true,
                "failed", 0, "lockedUntil", 0, "changePassword", temporary, "keys", new JSONArray());
        setPassword(user, password);
        return user;
    }

    private static void setPassword(JSONObject user, String password) throws Exception {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        user.put("salt", encode(salt)).put("passwordHash", encode(derive(password, salt))).put("failed", 0).put("lockedUntil", 0);
    }

    private void checkPassword(JSONObject user, String password, long now) throws Exception {
        long until = user.optLong("lockedUntil");
        if (until > now) throw new ApiError(429, "Acesso bloqueado temporariamente. Tente após " + Math.max(1, (until - now + MINUTE - 1) / MINUTE) + " min.");
        byte[] digest = derive(password, Base64.getUrlDecoder().decode(user.getString("salt")));
        if (!MessageDigest.isEqual(digest, Base64.getUrlDecoder().decode(user.getString("passwordHash")))) {
            int attempts = (until > 0 ? 0 : user.optInt("failed")) + 1;
            user.put("failed", attempts).put("lockedUntil", attempts >= settings().getInt("attempts") ? now + settings().getInt("lock") * MINUTE : 0);
            audit(user, "Senha rejeitada", attempts >= settings().getInt("attempts") ? "Bloqueio temporário aplicado" : "Falha na confirmação", now);
            throw new ApiError(403, "Senha inválida.", true);
        }
        user.put("failed", 0).put("lockedUntil", 0);
    }

    private static byte[] derive(String password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 210_000, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }

    private static void verifySignature(Ticket challenge, JSONObject input) throws Exception {
        try {
            String signature = field(input, "signature", 50, 180, "Assinatura");
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(publicKey(challenge.key));
            verifier.update(challenge.message.getBytes(StandardCharsets.UTF_8));
            if (verifier.verify(Base64.getUrlDecoder().decode(signature))) return;
        } catch (Exception ignored) { }
        throw new ApiError(403, "Assinatura do aparelho inválida.");
    }

    private static PublicKey publicKey(String encoded) {
        try {
            PublicKey key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.getUrlDecoder().decode(encoded)));
            if (key instanceof ECPublicKey && ((ECPublicKey) key).getParams().getCurve().getField().getFieldSize() == 256) return key;
        } catch (Exception ignored) { }
        throw new ApiError(400, "Chave de verificação incompatível.");
    }

    private static String binding(JSONObject payload) { return digest(canonical(payload)); }

    private static String canonical(Object value) {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            List<String> keys = new ArrayList<>();
            object.keys().forEachRemaining(keys::add);
            Collections.sort(keys);
            List<String> pairs = new ArrayList<>();
            for (String key : keys) pairs.add(JSONObject.quote(key) + ":" + canonical(object.get(key)));
            return "{" + String.join(",", pairs) + "}";
        }
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            List<String> values = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) values.add(canonical(array.get(i)));
            return "[" + String.join(",", values) + "]";
        }
        if (value == JSONObject.NULL) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        return JSONObject.quote(String.valueOf(value));
    }

    private static String securedKind(JSONObject input) { return choice(input, "kind", SECURED, "Operação"); }

    private void expirePasses(long now) {
        for (JSONObject p : list(rows("passes"))) {
            if ((p.getString("status").equals("approved") || p.getString("status").equals("awaiting_teacher")) && p.optLong("expiresAt") <= now) p.put("status", "expired");
            if (p.getString("status").equals("awaiting_teacher")) {
                JSONObject teacher = find(rows("users"), "id", p.optString("assignedTeacher"));
                if (teacher == null || !teacher.optBoolean("active")) p.put("status", "cancelled");
            }
        }
    }

    private void capacity(String classId, String type, boolean priority) {
        if (priority) return;
        int inClass = 0;
        int bathroom = 0;
        for (JSONObject pass : list(rows("passes"))) {
            if (!Set.of("approved", "out").contains(pass.getString("status"))) continue;
            if (pass.getString("classId").equals(classId)) inClass++;
            if (pass.getString("type").equals("bathroom")) bathroom++;
        }
        if (inClass >= settings().getInt("classLimit")) throw new ApiError(409, "Limite de circulação da turma atingido.");
        if (type.equals("bathroom") && bathroom >= settings().getInt("bathroomLimit")) throw new ApiError(409, "Capacidade do banheiro atingida.");
    }

    private JSONObject openPass(String studentId) {
        for (JSONObject pass : list(rows("passes"))) {
            if (pass.getString("studentId").equals(studentId) && OPEN.contains(pass.getString("status"))) return pass;
        }
        return null;
    }

    private JSONObject activeStudent(String id) {
        JSONObject student = byId(rows("students"), id, "Aluno");
        if (!student.optBoolean("active")) throw new ApiError(409, "Cadastro do aluno desativado.");
        return student;
    }

    private boolean canSeeClass(JSONObject user, String classId) {
        if (!user.getString("role").equals("teacher")) return true;
        JSONObject c = byId(rows("classes"), classId, "Turma");
        return user.getString("id").equals(c.optString("teacherId"));
    }
    private void checkClass(JSONObject user, String classId) {
        if (!canSeeClass(user, classId)) throw new ApiError(403, "Esta turma está fora do seu acesso.");
    }
    private static boolean manages(JSONObject user) { return Set.of("admin", "coord").contains(user.getString("role")); }
    private static void requireRole(JSONObject user, String... roles) {
        for (String role : roles) if (role.equals(user.getString("role"))) return;
        throw new ApiError(403, "Seu perfil não pode realizar esta operação.");
    }

    private void audit(JSONObject user, String action, String detail, long now) {
        rows("audit").put(obj("time", now, "actor", user.getString("name"), "action", action, "detail", detail));
    }
    private String detail(JSONObject pass, String method) {
        return byId(rows("students"), pass.getString("studentId"), "Aluno").getString("enrollment")
                + " · " + pass.getString("type") + " · " + method + (pass.optBoolean("priority") ? " · prioridade" : "");
    }
    private String uniqueCode() {
        String code;
        do {
            StringBuilder value = new StringBuilder("PE-");
            for (int i = 0; i < 8; i++) value.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
            code = value.toString();
        } while (find(rows("passes"), "code", code) != null);
        return code;
    }

    private void rate(String key, int limit, long now) {
        Rate rate = rates.computeIfAbsent(key, k -> new Rate(now + MINUTE));
        if (++rate.attempts > limit) throw new ApiError(429, "Muitas tentativas. Aguarde um minuto.");
    }
    private void expireMemory(long now) {
        rates.values().removeIf(r -> r.until <= now);
        sessions.values().removeIf(s -> s.expires <= now || now - s.seen >= settings().getInt("idle") * MINUTE);
        for (Map<String, Ticket> tickets : List.of(proofs, challenges, cardLinks)) tickets.values().removeIf(t -> t.until <= now || !sessions.containsKey(t.session));
    }
    private void revokeSessions(String userId) { sessions.values().removeIf(s -> s.user.equals(userId)); }
    private static ApiError sessionExpired() { return new ApiError(401, "Sessão encerrada. Entre novamente."); }
    private JSONObject settings() { return state.getJSONObject("settings"); }
    private JSONArray rows(String name) { return state.getJSONArray(name); }
    private static JSONObject defaults() {
        return obj("school", SCHOOL, "validity", 5, "duration", 10, "classLimit", 1, "bathroomLimit", 8,
                "attempts", 5, "lock", 15, "idle", 20, "retention", 90, "manual", true, "requireBiometric", false);
    }
    private static JSONObject byId(JSONArray array, String id, String label) {
        JSONObject value = find(array, "id", id);
        if (value == null) throw new ApiError(404, label + " não encontrado(a).");
        return value;
    }
    private static JSONObject find(JSONArray array, String key, String value) {
        if (value.isEmpty()) return null;
        for (int i = 0; i < array.length(); i++) {
            JSONObject object = array.getJSONObject(i);
            if (value.equals(object.optString(key))) return object;
        }
        return null;
    }
    private static List<JSONObject> list(JSONArray array) {
        List<JSONObject> output = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) output.add(array.getJSONObject(i));
        return output;
    }
    private static String field(JSONObject input, String key, int min, int max, String label) {
        String value = input.optString(key, "").trim();
        if (value.length() < min || value.length() > max || value.chars().anyMatch(c -> c < 32)) throw new ApiError(400, label + " deve ter de " + min + " a " + max + " caracteres.");
        return value;
    }
    private static String choice(JSONObject input, String key, Collection<String> options, String label) {
        String value = input.optString(key);
        if (!options.contains(value)) throw new ApiError(400, label + " inválido(a).");
        return value;
    }
    private static int number(JSONObject input, String key, int min, int max, String label) {
        Object raw = input.opt(key);
        if (!(raw instanceof Number)) throw new ApiError(400, label + " precisa ser um número inteiro.");
        double n = ((Number) raw).doubleValue();
        if (n < min || n > max || n != Math.rint(n)) throw new ApiError(400, label + " deve estar entre " + min + " e " + max + ".");
        return (int) n;
    }
    private static String username(JSONObject input) {
        String value = input.optString("username").trim().toLowerCase(Locale.ROOT);
        if (!value.matches("[a-z0-9][a-z0-9._@+-]{2,79}")) throw new ApiError(400, "Informe um usuário válido com 3 a 80 caracteres.");
        return value;
    }
    private static String passwordInput(JSONObject input, String name) {
        String password = input.optString(name);
        if (password.length() < 1 || password.length() > 128) throw new ApiError(400, "Informe a senha.");
        return password;
    }
    private static String newPassword(JSONObject input, String name) {
        String password = passwordInput(input, name);
        if (password.length() < 12 || password.trim().isEmpty()) throw new ApiError(400, "Use uma senha pessoal com 12 a 128 caracteres.");
        return password;
    }
    private static String uuid() { return UUID.randomUUID().toString(); }
    public static String randomToken(int bytes) {
        byte[] value = new byte[bytes]; RANDOM.nextBytes(value); return encode(value);
    }
    public static String encode(byte[] value) { return Base64.getUrlEncoder().withoutPadding().encodeToString(value); }
    public static String digest(String value) {
        try { return encode(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }
    private static boolean constantEquals(String a, String b) { return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8)); }
    public static JSONObject obj(Object... fields) {
        JSONObject value = new JSONObject();
        for (int i = 0; i < fields.length; i += 2) value.put((String) fields[i], fields[i + 1]);
        return value;
    }
    private static JSONObject ok() { return obj("ok", true); }
}
