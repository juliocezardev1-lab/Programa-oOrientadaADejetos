package br.com.passeescolar.server;

import br.com.passeescolar.core.PasseEngine;
import org.json.JSONArray;
import org.json.JSONObject;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import static br.com.passeescolar.core.PasseEngine.obj;

/** Contract checks use software signing keys and an injected clock, without biometric or NFC hardware. */
public final class SchoolFlowChecks {
    private static final String ADMIN = "senha-adm-ficticia";
    private static final String PERSONAL = "senha-pessoal-ficticia";
    private static final String TEMPORARY = "senha-temporaria-ficticia";
    private static long now = 1_799_000_000_000L;
    private static PasseEngine engine;
    private static int checks;

    private static final class Memory implements PasseEngine.Store {
        String text;
        boolean fail;
        public String load() { return text; }
        public void save(String value) throws java.io.IOException {
            if (fail) throw new java.io.IOException("falha simulada");
            text = value;
        }
    }

    public static void main(String[] args) throws Exception {
        Memory store = new Memory();
        engine = new PasseEngine(store, "inicio-ficticio", () -> now);
        check(call("boot", null, obj()).getString("school").equals(PasseEngine.SCHOOL), "colégio fixo antes da ativação ADM");
        call("setup", null, obj("school", "Nome arbitrário", "name", "ADM Teste", "username", "adm", "password", ADMIN, "setupCode", "inicio-ficticio"));
        String admin = login("adm", ADMIN);
        check(call("state", admin, obj()).getJSONObject("settings").getString("school").equals(PasseEngine.SCHOOL), "setup não cadastra outra escola");
        String teacher = createStaff(admin, "professor", "teacher");
        String other = createStaff(admin, "outro", "teacher");
        String gate = createStaff(admin, "apoio", "gate");
        JSONObject users = call("state", admin, obj());
        String teacherId = find(users.getJSONArray("staff"), "username", "professor").getString("id");
        String otherId = find(users.getJSONArray("staff"), "username", "outro").getString("id");
        call("admin/class", admin, obj("name", "3 DS", "shift", "Manhã", "teacherId", teacherId));
        call("admin/class", admin, obj("name", "2 DS", "shift", "Manhã"));
        String classroom = find(call("state", admin, obj()).getJSONArray("classes"), "name", "3 DS").getString("id");
        String outside = find(call("state", admin, obj()).getJSONArray("classes"), "name", "2 DS").getString("id");
        call("admin/student", admin, obj("name", "Aluno Teste", "enrollment", "QA100", "classId", classroom));
        call("admin/student", admin, obj("name", "Outra Aluna", "enrollment", "QA200", "classId", classroom));
        call("admin/student", admin, obj("name", "Aluna Segunda Turma", "enrollment", "QA300", "classId", outside));
        JSONObject options = call("student/options", null, obj());
        check(options.getJSONArray("teachers").length() == 2 && !options.has("students"), "acesso estudante revela somente turmas e nomes de professores");
        check(!options.toString().contains("username") && !options.toString().contains("keyIds"), "opções públicas ocultam usuários e vínculos biométricos");
        secure("admin/settings", "settings", admin, ADMIN, call("state", admin, obj()).getJSONObject("settings").put("duration", 3));
        String access = PasseEngine.randomToken(32);
        JSONObject request = obj("name", "Aluno Teste", "enrollment", "QA100", "classId", classroom, "teacherId", teacherId, "accessToken", access);
        reject(403, () -> call("student/request", null, new JSONObject(request.toString()).put("name", "Nome incorreto")), "ficha exige os dados cadastrados");
        JSONObject response = call("student/request", null, request);
        JSONObject pass = response.getJSONObject("pass");
        String id = pass.getString("id");
        check(pass.getInt("minutes") >= 5, "previsão de retorno respeita o mínimo do banheiro");
        check(pass.getString("status").equals("awaiting_teacher") && !pass.has("departedAt"), "ficha aguarda biometria sem iniciar tempo de saída");
        check(!response.toString().contains("guestHash") && !store.text.contains(access), "capacidade de acompanhamento armazenada como hash");
        check(call("student/request", null, request).getJSONObject("pass").getString("id").equals(id), "reenvio da ficha não duplica pedido");
        reject(409, () -> call("student/request", null, new JSONObject(request.toString()).put("accessToken", PasseEngine.randomToken(32))), "outro aparelho não obtém ficha aberta por matrícula");
        JSONObject guest = obj("accessToken", access, "requestId", id);
        reject(403, () -> call("student/status", null, obj("accessToken", PasseEngine.randomToken(32), "requestId", id)), "acompanhamento exige segredo da própria ficha");
        reject(403, () -> call("student/status", null, obj("accessToken", access, "requestId", "outro-id")), "segredo não pode consultar outro pedido");
        JSONObject approval = obj("id", id);
        reject(403, () -> call("verify/password", teacher, obj("kind", "student-approve", "payload", approval, "password", PERSONAL)), "ficha de estudante exige biometria mesmo com regra geral opcional");
        reject(403, () -> call("pass/student-approve", other, obj("payload", approval)), "outro professor não autoriza a ficha");
        reject(403, () -> call("pass/student-approve", teacher, obj("payload", approval)), "professor precisa de prova biométrica");
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        String key = enroll(teacher, pair);
        JSONObject biometric = biometricProof(teacher, key, pair, approval);
        JSONObject authorized = call("pass/student-approve", teacher, biometric).getJSONObject("pass");
        check(authorized.getString("status").equals("approved") && authorized.getString("approvalMethod").equals("biometria"), "assinatura válida libera a ficha para a equipe");
        check(!authorized.has("departedAt"), "autorização biométrica ainda não inicia cronômetro");
        reject(409, () -> call("pass/student-approve", teacher, biometric), "aprovação repetida não cria outra saída");
        JSONObject move = obj("accessToken", access, "requestId", id, "passId", id, "direction", "out");
        reject(401, () -> call("student/confirm", null, move), "estudante não valida botão sem equipe autenticada");
        reject(403, () -> call("student/confirm", teacher, move), "professor não substitui validação da equipe de apoio");
        JSONObject settings = call("state", admin, obj()).getJSONObject("settings").put("manual", false).put("school", "Nome indevido");
        secure("admin/settings", "settings", admin, ADMIN, settings);
        check(call("state", admin, obj()).getJSONObject("settings").getString("school").equals(PasseEngine.SCHOOL), "regras ADM preservam identidade fixa");
        JSONObject started = call("student/confirm", gate, move).getJSONObject("pass");
        check(started.getString("status").equals("out") && started.getLong("departedAt") == now, "validação da equipe inicia tempo mesmo com código manual desativado");
        check(started.getLong("unlockAt") == now + PasseEngine.BATHROOM_MINIMUM, "API grava cinco minutos completos");
        reject(409, () -> call("student/confirm", gate, move), "duplo toque não reinicia cronômetro");
        JSONObject finish = new JSONObject(move.toString()).put("direction", "return");
        reject(409, () -> call("student/confirm", gate, finish), "conclusão imediata bloqueada pela API");
        JSONObject teacherState = call("state", teacher, obj());
        JSONObject teacherPass = find(teacherState.getJSONArray("passes"), "id", id);
        check(teacherPass.getLong("departedAt") == now && teacherState.getLong("serverTime") == now, "painel professor recebe referência do cronômetro");
        now += 120_000;
        check(call("student/status", null, guest).getJSONObject("pass").getLong("unlockAt") == started.getLong("unlockAt"), "atualização mantém prazo original");
        engine = new PasseEngine(store, "inicio-ficticio", () -> now);
        String gateAfterRestart = login("apoio", PERSONAL);
        String adminAfterRestart = login("adm", ADMIN);
        String teacherAfterRestart = login("professor", PERSONAL);
        check(call("student/status", null, guest).getJSONObject("pass").getString("status").equals("out"), "reinício conserva ficha e validação da saída");
        now += 179_999;
        String activeGate = gateAfterRestart;
        reject(409, () -> call("student/confirm", activeGate, finish), "retorno bloqueado até o último milissegundo");
        now++;
        JSONObject returned = call("student/confirm", gateAfterRestart, finish).getJSONObject("pass");
        check(returned.getString("status").equals("returned") && returned.getLong("returnedAt") - returned.getLong("departedAt") == 300_000, "conclusão liberada exatamente aos cinco minutos");
        reject(409, () -> call("student/confirm", activeGate, finish), "conclusão não pode ser repetida");
        String access2 = PasseEngine.randomToken(32);
        JSONObject second = call("student/request", null, obj("name", "Aluna Segunda Turma", "enrollment", "QA300", "classId", outside, "teacherId", teacherId, "accessToken", access2)).getJSONObject("pass");
        check(find(call("state", teacherAfterRestart, obj()).getJSONArray("students"), "enrollment", "QA300") != null, "professor consulta dados do aluno que solicitou sua autorização");
        String activeTeacher = teacherAfterRestart;
        String activeAdmin = adminAfterRestart;
        secure("admin/key-revoke", "key-revoke", adminAfterRestart, ADMIN, obj("userId", teacherId, "keyId", key));
        reject(401, () -> call("state", activeTeacher, obj()), "revogar vínculo encerra sessão do professor");
        String reopenedTeacher = login("professor", PERSONAL);
        reject(409, () -> call("verify/options", reopenedTeacher, obj("kind", "student-approve", "payload", obj("id", second.getString("id")), "keyId", key)), "chave revogada não produz nova autorização");
        String access3 = PasseEngine.randomToken(32);
        JSONObject pending = call("student/request", null, obj("name", "Outra Aluna", "enrollment", "QA200", "classId", classroom, "teacherId", otherId, "accessToken", access3)).getJSONObject("pass");
        secure("admin/staff-state", "staff-state", activeAdmin, ADMIN, obj("id", otherId, "active", false));
        check(call("student/status", null, obj("accessToken", access3, "requestId", pending.getString("id"))).getJSONObject("pass").getString("status").equals("cancelled"), "suspensão de professor encerra pedido ainda não autorizado");
        store.text = store.text.replace(PasseEngine.SCHOOL, "Minha escola antiga");
        engine = new PasseEngine(store, "inicio-ficticio", () -> now);
        check(call("state", login("adm", ADMIN), obj()).getJSONArray("students").length() == 3, "migração conserva cadastros existentes");
        check(call("boot", null, obj()).getString("school").equals(PasseEngine.SCHOOL), "migração aplica nome fixo à base antiga");
        checkTestAccessAndCatalog();
        System.out.println(checks + " verificações do fluxo Sagrada Família passaram.");
    }

    private static void checkTestAccessAndCatalog() throws Exception {
        List<String> catalog = List.of("6A", "6B", "6C", "6D", "7A", "7B", "7C", "7D", "8A", "8B", "8C", "8D",
                "9A", "9B", "9C", "9D", "1A", "1B", "1C", "1D", "2A", "2B", "2C", "2D", "3A", "3B", "3C", "3D", "DS", "FDA", "FDB");
        JSONObject adminInput = obj("username", "ADM", "password", PERSONAL, "access", "admin");
        JSONObject teacherInput = obj("username", "ADM", "password", PERSONAL, "access", "teacher");

        Memory school = new Memory();
        engine = new PasseEngine(school, "inicio-ficticio", () -> now);
        check(!call("boot", null, obj()).getBoolean("initialized"), "base normal exige ativação ADM");
        call("setup", null, obj("name", "Administração", "username", "secretaria", "password", ADMIN, "setupCode", "inicio-ficticio"));
        String admin = login("secretaria", ADMIN);
        reject(403, () -> call("login", null, adminInput), "conta de teste ausente na base da escola");
        reject(403, () -> call("login", null, teacherInput), "acesso de professor de teste ausente na base da escola");
        JSONArray classes = call("state", admin, obj()).getJSONArray("classes");
        check(classNames(classes).equals(catalog), "31 turmas predefinidas no cadastro ADM");
        check(classNames(call("student/options", null, obj()).getJSONArray("classes")).equals(catalog), "mesmo catálogo na ficha de estudante");

        JSONObject legacy = new JSONObject(school.text);
        legacy.remove("defaultClassesSeeded");
        legacy.put("classes", new JSONArray().put(obj("id", "turma-anterior", "name", "6º ano A", "shift", "Tarde", "teacherId", "")));
        legacy.put("students", new JSONArray().put(obj("id", "aluno-anterior", "name", "Aluno Anterior", "enrollment", "ANT01", "classId", "turma-anterior", "active", true)));
        school.text = legacy.toString();
        engine = new PasseEngine(school, "inicio-ficticio", () -> now);
        JSONObject migrated = call("state", login("secretaria", ADMIN), obj());
        JSONArray migratedClasses = migrated.getJSONArray("classes");
        check(migratedClasses.length() == 31 && !classNames(migratedClasses).contains("6A"), "migração reconhece 6º ano A sem duplicar turma");
        check(find(migratedClasses, "id", "turma-anterior").getString("shift").equals("Tarde") &&
                find(migrated.getJSONArray("students"), "id", "aluno-anterior").getString("classId").equals("turma-anterior"), "migração mantém turno e vínculo do aluno");
        String migratedText = school.text;
        engine = new PasseEngine(school, "inicio-ficticio", () -> now);
        check(school.text.equals(migratedText), "reinício preserva catálogo migrado");

        Memory test = new Memory();
        engine = PasseEngine.forLocalTest(test, PERSONAL);
        check(call("boot", null, obj()).getBoolean("initialized"), "ADM de teste já ativado");
        reject(403, () -> call("login", null, obj("username", "ADM", "password", ADMIN, "access", "teacher")), "senha de teste é verificada no perfil de professor");
        JSONObject adminSession = call("login", null, adminInput);
        JSONObject teacherSession = call("login", null, teacherInput);
        check(adminSession.getJSONObject("user").getString("role").equals("admin") && teacherSession.getJSONObject("user").getString("role").equals("teacher"),
                "mesmo login inicial abre o perfil selecionado");
        String testAdmin = adminSession.getString("token");
        String testTeacher = teacherSession.getString("token");
        JSONObject testState = call("state", testAdmin, obj());
        check(testState.getJSONArray("students").length() == 0 && classNames(testState.getJSONArray("classes")).equals(catalog), "base de teste tem catálogo próprio e começa sem alunos");
        reject(403, () -> call("admin/class", testTeacher, obj("name", "Turma indevida", "shift", "Manhã")), "professor de teste mantém permissões de professor");
        String sixth = find(testState.getJSONArray("classes"), "name", "6A").getString("id");
        call("admin/student", testAdmin, obj("name", "Aluno Fictício", "enrollment", "DEMO01", "classId", sixth));
        call("admin/class", testAdmin, obj("name", "Turma adicional", "shift", "A definir"));
        check(call("state", testTeacher, obj()).getJSONArray("students").length() == 1, "professor de teste consulta aluno cadastrado em turma predefinida");
        String teacherId = teacherSession.getJSONObject("user").getString("id");
        JSONObject request = call("student/request", null, obj("name", "Aluno Fictício", "enrollment", "DEMO01", "classId", sixth,
                "teacherId", teacherId, "accessToken", PasseEngine.randomToken(32)));
        check(request.getJSONObject("pass").getString("status").equals("awaiting_teacher"), "estudante usa a turma e o professor de teste cadastrados");
        engine = PasseEngine.forLocalTest(test, PERSONAL);
        JSONObject reopened = call("state", call("login", null, adminInput).getString("token"), obj());
        check(reopened.getJSONArray("classes").length() == 32 && reopened.getJSONArray("students").length() == 1, "reinício preserva cadastros de teste");
        check(school.text.equals(migratedText) && !test.text.contains(PERSONAL), "teste preserva a base da escola e guarda somente o hash da senha");
    }

    private static List<String> classNames(JSONArray classes) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < classes.length(); i++) names.add(classes.getJSONObject(i).getString("name"));
        return names;
    }

    private static JSONObject call(String route, String token, JSONObject data) { return engine.call(route, token, data, "fluxo-teste"); }
    private static String login(String user, String password) { return call("login", null, obj("username", user, "password", password)).getString("token"); }
    private static String createStaff(String admin, String name, String role) {
        secure("admin/staff", "staff", admin, ADMIN, obj("name", "Teste " + name, "username", name, "role", role, "password", TEMPORARY));
        String token = login(name, TEMPORARY);
        call("password/change", token, obj("oldPassword", TEMPORARY, "newPassword", PERSONAL));
        return token;
    }
    private static JSONObject secure(String route, String kind, String token, String password, JSONObject payload) {
        String proof = call("verify/password", token, obj("kind", kind, "password", password, "payload", payload)).getString("proof");
        return call(route, token, obj("payload", payload, "proof", proof));
    }
    private static String enroll(String token, KeyPair pair) throws Exception {
        JSONObject options = call("keys/options", token, obj("publicKey", PasseEngine.encode(pair.getPublic().getEncoded()), "password", PERSONAL));
        return call("keys/register", token, obj("id", options.getString("id"), "signature", sign(options.getString("message"), pair))).getString("keyId");
    }
    private static JSONObject biometricProof(String token, String keyId, KeyPair pair, JSONObject payload) throws Exception {
        JSONObject options = call("verify/options", token, obj("kind", "student-approve", "payload", payload, "keyId", keyId));
        String proof = call("verify/biometric", token, obj("kind", "student-approve", "id", options.getString("id"), "payload", payload, "signature", sign(options.getString("message"), pair))).getString("proof");
        return obj("payload", payload, "proof", proof);
    }
    private static String sign(String message, KeyPair pair) throws Exception {
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(pair.getPrivate());
        signature.update(message.getBytes(StandardCharsets.UTF_8));
        return PasseEngine.encode(signature.sign());
    }
    private static JSONObject find(JSONArray array, String field, String value) {
        for (int i = 0; i < array.length(); i++) if (array.getJSONObject(i).optString(field).equals(value)) return array.getJSONObject(i);
        throw new AssertionError("Registro não encontrado " + value);
    }
    private static void reject(int status, Callable<?> action, String label) throws Exception {
        try { action.call(); } catch (PasseEngine.ApiError error) { check(error.status == status, label + " [" + error.status + "]"); return; }
        throw new AssertionError(label);
    }
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
        System.out.println("OK " + label);
    }
}
