package br.com.passeescolar.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import br.com.passeescolar.core.PasseEngine;
import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static br.com.passeescolar.android.Ui.*;
import static br.com.passeescolar.core.PasseEngine.obj;

public final class MainActivity extends Activity {
    private static final int TEXT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    private static final int USERNAME = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
    private static final int EXPORT = 21;
    private static final Locale PT = new Locale("pt", "BR");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm", PT);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean scanningTag = new AtomicBoolean();
    private final Handler main = new Handler(Looper.getMainLooper());
    private long lastInteraction = SystemClock.elapsedRealtime();
    private long serverAnchor;
    private long elapsedAnchor;
    private long lastRefresh;
    private final java.util.Map<TextView, Long> elapsedLabels = new java.util.HashMap<>();
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (isDestroyed()) return;
            if (foreground) {
                for (var label : elapsedLabels.entrySet()) label.getKey().setText("Fora de sala há " + duration(now() - label.getValue()));
                if (session != null && !busy && Set.of("home", "passes").contains(screen) && SystemClock.elapsedRealtime() - lastRefresh > 10_000) refreshDashboard();
            }
            main.postDelayed(this, 1_000);
        }
    };
    private final Runnable idleGuard = new Runnable() {
        @Override public void run() {
            if (!isDestroyed()) {
                enforceIdle();
                main.postDelayed(this, 15_000);
            }
        }
    };
    private Ui ui;
    private SharedPreferences preferences;
    private SchoolApi api;
    private JSONObject boot;
    private JSONObject data;
    private JSONObject user;
    private String session;
    private String address = "";
    private String fingerprint = "";
    private String screen = "entry";
    private String filter = "open";
    private boolean busy;
    private boolean foreground;
    private ProgressBar progress;
    private CancellationSignal biometric;
    private NfcAdapter nfc;
    private Scan scan = Scan.OFF;
    private volatile int scanEpoch;
    private JSONObject cardTicket;
    private JSONObject cardStudent;
    private boolean cardWritten;
    private JSONObject foundPass;
    private String lookupMethod;
    private String lookupValue;
    private String gateNotice = "";
    private String pendingExport;
    private String registeredKey = "";
    private enum Scan { OFF, READ, WRITE }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow().setDecorFitsSystemWindows(false);
        ui = new Ui(this);
        preferences = getSharedPreferences("connection", MODE_PRIVATE);
        if (StudentActivity.mustResume(this)) {
            startActivity(new Intent(this, StudentActivity.class));
            finish();
            return;
        }
        nfc = NfcAdapter.getDefaultAdapter(this);
        entry();
        var insets = getWindow().getInsetsController();
        if (insets != null) insets.setSystemBarsAppearance(
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        connect(SchoolApi.selectedAddress(preferences), preferences.getString("fingerprint", ""));
        main.postDelayed(idleGuard, 15_000);
        main.postDelayed(ticker, 1_000);
    }

    private void connect(String requestedAddress, String requestedPin) {
        if (session != null) return;
        String target = requestedAddress.trim();
        work(() -> {
            SchoolApi connection = SchoolApi.open(this, target, requestedPin);
            JSONObject status = connection.call("boot", null, obj());
            return new Connection(connection, status);
        }, connection -> {
            api = connection.api;
            boot = connection.status;
            address = target;
            SharedPreferences.Editor config = preferences.edit().putBoolean("testMode", testing());
            if (!testing()) config.putString("address", address).putString("fingerprint", requestedPin.trim());
            config.apply();
            fingerprint = preferences.getString("fingerprint", "");
            String requestedRole = getIntent().getStringExtra("loginRole");
            getIntent().removeExtra("loginRole");
            if (requestedRole == null) entry(); else loginForm(requestedRole);
        });
    }
    private static final class Connection {
        final SchoolApi api;
        final JSONObject status;
        Connection(SchoolApi api, JSONObject status) { this.api = api; this.status = status; }
    }

    private void entry() {
        screen = "entry";
        LinearLayout content = layout(false);
        LinearLayout hero = ui.card(SOFT);
        ImageView emblem = new ImageView(this);
        emblem.setImageResource(R.drawable.ic_passe);
        hero.addView(emblem, new LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)));
        ui.add(hero, ui.text(APP_NAME, 26, PRIMARY, true), 16);
        ui.add(hero, ui.text("Colégio Estadual · Campo Largo, PR", 14, MUTED, false), 8);
        ui.add(hero, ui.text("Cuidado e organização\nna nossa escola", 22, DARK, true), 20);
        ui.add(content, hero, 8);
        title(content, "Como você vai entrar?", testing() ? "Ambiente de teste local · cadastros separados" : "Escolha seu acesso para continuar.");
        ui.add(content, ui.button("Sou estudante", true, () -> startActivity(new Intent(this, StudentActivity.class))), 0);
        ui.add(content, ui.button("Sou professor", false, () -> loginForm("teacher")), 12);
        ui.add(content, ui.button("Sou ADM", false, () -> loginForm("admin")), 12);
        ui.add(content, ui.button("Modo de conexão", false, this::connectionForm), 22);
        paragraph(content, "Rua XV de Novembro, 1775 · Centro\nCampo Largo, Paraná");
    }

    private void loginForm(String access) {
        if (boot == null) { alert("Aguarde a conexão com a base."); return; }
        if (!boot.optBoolean("initialized")) {
            if (access.equals("admin")) setupForm();
            else alert("O ADM precisa ativar o acesso e cadastrar a equipe.");
            return;
        }
        screen = "login";
        LinearLayout content = layout(false);
        back(content, this::entry);
        title(content, access.equals("teacher") ? "Acesso do professor" : "Acesso ADM",
                testing() ? APP_NAME + " · modo de teste" : APP_NAME);
        EditText username = ui.field(content, "Usuário", "Seu usuário cadastrado", testing() ? PasseEngine.TEST_USERNAME : "", USERNAME, 80);
        username.setAutofillHints(View.AUTOFILL_HINT_USERNAME);
        EditText password = ui.password(content, "Senha");
        password.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        ui.add(content, ui.button("Entrar", true, () -> {
            hideKeyboard();
            call("login", obj("username", value(username), "password", value(password), "access", access), result -> {
                password.setText("");
                session = result.optString("token");
                user = result.optJSONObject("user");
                boolean allowed = access.equals("teacher") ? role().equals("teacher") : Set.of("admin", "coord", "gate").contains(role());
                if (!allowed) { logout(); alert("Use o acesso correspondente ao seu perfil."); return; }
                lastInteraction = SystemClock.elapsedRealtime();
                if (user.optBoolean("changePassword")) passwordForm(true); else reload("home");
            });
        }), 0);
    }

    private void connectionForm() {
        screen = "connection";
        LinearLayout content = layout(false);
        back(content, this::entry);
        title(content, "Modo de conexão", "Escolha onde ficam os cadastros e os registros.");
        LinearLayout local = ui.card(SOFT);
        local.addView(ui.text("Aparelho único", 17, DARK, true));
        ui.add(local, ui.text("Banco local protegido. Os perfis entram neste celular.", 14, MUTED, false), 8);
        ui.add(local, ui.button("Usar este aparelho", true, () -> connect("", "")), 13);
        ui.add(content, local, 4);
        LinearLayout test = ui.card(SOFT);
        test.addView(ui.text("Ambiente de teste", 17, DARK, true));
        ui.add(test, ui.text("Login ADM pronto e cadastros separados dos dados da escola.", 14, MUTED, false), 8);
        if (testing()) {
            ui.add(test, ui.button("Voltar à base da escola", false, () -> connect(preferences.getString("address", ""), fingerprint)), 13);
        } else {
            ui.add(test, ui.button("Usar modo de teste", false, () -> connect(SchoolApi.TEST_ADDRESS, "")), 13);
        }
        ui.add(content, test, 12);
        heading(content, "Servidor da escola");
        paragraph(content, "Abra a API que acompanha o projeto em um computador e informe o endereço HTTPS exibido.");
        EditText url = ui.field(content, "Endereço HTTPS", "https://192.168.1.10:8443", preferences.getString("address", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, 250);
        EditText pin = ui.field(content, "Impressão SHA-256 do certificado", "Obrigatória para certificado autoassinado", fingerprint, InputType.TYPE_CLASS_TEXT, 100);
        ui.add(content, ui.button("Conectar ao servidor", true, () -> {
            if (value(url).trim().isEmpty()) { alert("Informe o endereço HTTPS do servidor."); return; }
            hideKeyboard();
            connect(value(url), value(pin));
        }), 0);
    }

    private boolean testing() { return SchoolApi.TEST_ADDRESS.equals(address); }

    private void setupForm() {
        screen = "setup";
        LinearLayout content = layout(false);
        back(content, this::entry);
        title(content, "Ativar primeiro ADM", APP_NAME);
        EditText name = ui.field(content, "Seu nome", "Nome do administrador", "", TEXT, 80);
        EditText username = ui.field(content, "Usuário do administrador", "Ex.: coordenacao", "", USERNAME, 80);
        EditText secret = ui.password(content, "Crie uma senha de 12 ou mais caracteres");
        EditText confirm = ui.password(content, "Confirme a senha");
        EditText setup = boot.optBoolean("setupCodeRequired") ? ui.field(content, "Código inicial do servidor", "Exibido no computador da escola", "", InputType.TYPE_CLASS_TEXT, 50) : null;
        ui.add(content, ui.button("Ativar acesso ADM", true, () -> {
            if (!value(secret).equals(value(confirm))) { alert("As senhas precisam ser iguais."); return; }
            hideKeyboard();
            call("setup", obj("school", PasseEngine.SCHOOL, "name", value(name), "username", value(username), "password", value(secret),
                    "setupCode", setup == null ? "" : value(setup)), result -> {
                toast("ADM ativado. Entre com seu usuário.");
                getIntent().putExtra("loginRole", "admin");
                connect(address, fingerprint);
            });
        }), 0);
    }

    private void passwordForm(boolean first) {
        screen = "password";
        LinearLayout content = layout(!first);
        back(content, first ? this::logout : () -> navigate("security"));
        title(content, first ? "Crie sua senha pessoal" : "Alterar senha", first ? "A senha temporária libera apenas esta etapa." : "A troca encerra as outras sessões desta conta.");
        EditText old = ui.password(content, first ? "Senha temporária" : "Senha atual");
        EditText next = ui.password(content, "Nova senha · mínimo de 12 caracteres");
        EditText confirmation = ui.password(content, "Repita a nova senha");
        ui.add(content, ui.button("Salvar senha pessoal", true, () -> {
            if (!value(next).equals(value(confirmation))) { alert("As senhas precisam ser iguais."); return; }
            hideKeyboard();
            call("password/change", obj("oldPassword", value(old), "newPassword", value(next)), response -> {
                user = response.optJSONObject("user");
                toast("Senha pessoal atualizada.");
                reload(first ? "home" : "security");
            });
        }), 0);
    }

    private void reload(String destination) {
        call("state", obj(), response -> {
            data = response;
            syncClock(response);
            user = response.optJSONObject("user");
            refreshKey();
            navigate(destination);
        });
    }

    private void navigate(String destination) {
        if (busy) return;
        stopReader();
        if (!destination.equals("card")) { cardTicket = null; cardWritten = false; }
        screen = destination;
        switch (destination) {
            case "home": home(); break;
            case "passes": passes(); break;
            case "issue": issueForm(); break;
            case "gate": gate(); break;
            case "manage": management(); break;
            case "staff": staff(); break;
            case "directory": directory(); break;
            case "settings": settingsForm(); break;
            case "audit": audit(); break;
            case "security": security(); break;
            case "students": teacherStudents(); break;
            default: home(); break;
        }
    }

    private void home() {
        LinearLayout content = layout(true);
        LinearLayout hero = ui.card(SOFT);
        TextView label = ui.eyebrow(role().equals("teacher") ? "PAINEL DO PROFESSOR" : "PAINEL ADM");
        label.setTextColor(PRIMARY);
        hero.addView(label);
        ui.add(hero, ui.text(APP_NAME, 25, PRIMARY, true), 10);
        ui.add(hero, ui.text(user.optString("name") + " · " + roleLabel(role()), 14, MUTED, false), 8);
        ui.add(content, hero, 2);
        int out = 0, pending = 0, late = 0, active = 0;
        long now = now();
        for (JSONObject pass : items("passes")) {
            switch (pass.optString("status")) {
                case "out": out++; if (pass.optLong("returnAt") < now) late++; break;
                case "pending": pending++; break;
                case "approved": if (pass.optLong("expiresAt") > now) active++; break;
                default: break;
            }
        }
        LinearLayout first = ui.row();
        ui.weight(first, stat("Em circulação", out, false), 0);
        ui.weight(first, stat("Retorno atrasado", late, late > 0), 10);
        ui.add(content, first, 14);
        LinearLayout second = ui.row();
        ui.weight(second, stat("Liberadas", active, false), 0);
        ui.weight(second, stat("Aguardam análise", pending, pending > 0), 10);
        ui.add(content, second, 10);
        if (!role().equals("gate")) ui.add(content, ui.button("+  Nova autorização", true, () -> navigate("issue")), 17);
        ui.add(content, ui.button("Abrir leitor NFC e código", role().equals("gate"), () -> {
            gateNotice = ""; foundPass = null; navigate("gate");
        }), 11);
        if (role().equals("teacher")) {
            heading(content, "Pedidos de biometria");
            boolean waiting = false;
            for (JSONObject pass : items("passes")) if (pass.optString("status").equals("awaiting_teacher") && pass.optString("assignedTeacher").equals(user.optString("id"))) {
                ui.add(content, passRow(pass), 9); waiting = true;
            }
            if (!waiting) paragraph(content, "Nenhuma ficha aguardando sua autorização.");
            ui.add(content, ui.button("Consultar meus alunos", false, () -> navigate("students")), 12);
        }
        heading(content, "Passagens em andamento");
        boolean hasOpen = false;
        int count = 0;
        for (JSONObject pass : items("passes")) {
            if (!isOpen(pass)) continue;
            hasOpen = true;
            ui.add(content, passRow(pass), 8);
            if (++count == 4) break;
        }
        if (!hasOpen) paragraph(content, "Nenhuma autorização em andamento.");
        ui.add(content, ui.button("Atualizar dados", false, () -> reload("home")), 16);
    }

    private LinearLayout stat(String label, int value, boolean warn) {
        LinearLayout card = ui.card(warn ? AMBER_BG : WHITE);
        card.addView(ui.text(label, 12, warn ? AMBER : MUTED, true));
        ui.add(card, ui.text(String.format(PT, "%02d", value), 29, warn ? AMBER : INK, true), 7);
        return card;
    }

    private void passes() {
        LinearLayout content = layout(true);
        title(content, "Autorizações", "Emissão, acompanhamento e histórico.");
        if (!role().equals("gate")) ui.add(content, ui.button("+  Nova autorização", true, () -> navigate("issue")), 4);
        LinearLayout filters = ui.row();
        ui.weight(filters, ui.button("Em andamento", filter.equals("open"), () -> { filter = "open"; passes(); }), 0);
        ui.weight(filters, ui.button("Histórico", filter.equals("all"), () -> { filter = "all"; passes(); }), 9);
        ui.add(content, filters, 14);
        int shown = 0;
        for (JSONObject pass : items("passes")) {
            if (filter.equals("open") && !isOpen(pass)) continue;
            ui.add(content, passRow(pass), 10);
            if (++shown >= 70) break;
        }
        if (shown == 0) paragraph(content, "Nenhuma passagem nesta lista.");
        if (shown >= 70) paragraph(content, "Exibindo as 70 autorizações mais recentes deste filtro.");
        ui.add(content, ui.button("Atualizar autorizações", false, () -> reload("passes")), 15);
    }

    private LinearLayout passRow(JSONObject pass) {
        LinearLayout card = ui.card(WHITE);
        LinearLayout header = ui.row();
        TextView name = ui.text(pass.optString("student"), 16, INK, true);
        header.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(ui.badge(statusLabel(pass), isAttention(pass) ? AMBER_BG : SOFT, isAttention(pass) ? AMBER : DARK));
        card.addView(header);
        ui.add(card, ui.text(pass.optString("className") + "  ·  " + typeLabel(pass.optString("type")), 13, MUTED, false), 7);
        ui.add(card, ui.text(date(pass.optLong("requestedAt")), 12, MUTED, false), 6);
        if (pass.optString("status").equals("out")) {
            TextView elapsed = ui.text("Fora de sala há " + duration(now() - pass.optLong("departedAt")), 18, PRIMARY, true);
            elapsedLabels.put(elapsed, pass.optLong("departedAt"));
            ui.add(card, elapsed, 11);
        }
        card.setOnClickListener(v -> passDetail(pass));
        card.setFocusable(true);
        return card;
    }

    private void passDetail(JSONObject pass) {
        screen = "passDetail";
        stopReader();
        LinearLayout content = layout(true);
        back(content, () -> navigate("passes"));
        title(content, pass.optString("student"), pass.optString("className") + " · Matrícula " + pass.optString("enrollment"));
        LinearLayout card = ui.card(WHITE);
        card.addView(ui.text(typeLabel(pass.optString("type")), 18, INK, true));
        ui.add(card, ui.text(statusLabel(pass), 14, isAttention(pass) ? AMBER : DARK, true), 8);
        ui.add(card, ui.text("Solicitante  " + pass.optString("issuer") + "\nVerificação  " + pass.optString("approvalMethod") +
                "\nSolicitada  " + date(pass.optLong("requestedAt")), 13, MUTED, false), 10);
        if (pass.has("departedAt")) ui.add(card, ui.text("Saída  " + date(pass.optLong("departedAt")), 13, MUTED, false), 6);
        if (pass.has("returnAt") && pass.optString("status").equals("out")) ui.add(card, ui.text("Retorno previsto  " + date(pass.optLong("returnAt")), 13, MUTED, false), 6);
        if (pass.has("returnedAt")) ui.add(card, ui.text("Retorno  " + date(pass.optLong("returnedAt")), 13, MUTED, false), 6);
        if (pass.optString("type").equals("exit")) ui.add(card, ui.text("Responsável  " + pass.optString("guardian") + "\nReferência  " + pass.optString("reference"), 13, MUTED, false), 10);
        ui.add(content, card, 4);
        String status = pass.optString("status");
        if (status.equals("awaiting_teacher") && role().equals("teacher") && pass.optString("assignedTeacher").equals(user.optString("id"))) {
            paragraph(content, "Confira o aluno e use sua biometria para autorizar. A equipe de apoio valida o início da ida ao banheiro.");
            ui.add(content, ui.button("Autorizar com biometria", true, () -> verified("student-approve", obj("id", pass.optString("id")), "pass/student-approve", result -> {
                toast("Biometria confirmada. Aguardando a equipe de apoio."); reload("home");
            })), 12);
        }
        if (Set.of("approved", "out").contains(status) && !pass.optString("code").isEmpty()) {
            LinearLayout code = ui.card(SOFT);
            code.addView(ui.eyebrow("CÓDIGO DE CONFIRMAÇÃO"));
            TextView number = ui.text(pass.optString("code"), 25, DARK, true);
            number.setTextIsSelectable(true);
            ui.add(code, number, 8);
            if (status.equals("approved")) ui.add(code, ui.text("Válido para saída até " + date(pass.optLong("expiresAt")), 13, MUTED, false), 8);
            ui.add(content, code, 12);
            if (settings().optBoolean("manual")) ui.add(content, ui.button("Conferir no leitor", true, () -> {
                foundPass = null;
                gateNotice = "";
                navigate("gate");
                lookup("code", pass.optString("code"));
            }), 12);
        }
        if (status.equals("pending") && manages()) {
            ui.add(content, ui.button("Aprovar saída", true, () -> resolve(pass, true)), 14);
            ui.add(content, ui.button("Recusar saída", false, () -> resolve(pass, false)), 8);
        }
        if (Set.of("awaiting_teacher", "approved", "pending").contains(status) && !role().equals("gate")) {
            ui.add(content, ui.button("Cancelar autorização", false, () -> verified("cancel", obj("id", pass.optString("id")), "pass/cancel", response -> {
                toast("Autorização cancelada."); reload("passes");
            })), 12);
        }
    }

    private void resolve(JSONObject pass, boolean approve) {
        verified("resolve", obj("id", pass.optString("id"), "approve", approve), "pass/resolve", response -> {
            toast(approve ? "Saída aprovada." : "Saída recusada.");
            reload("passes");
        });
    }

    private void issueForm() {
        LinearLayout content = layout(true);
        back(content, () -> navigate("passes"));
        title(content, "Nova autorização", "Identifique o aluno, o destino e o tempo previsto.");
        if (role().equals("gate")) { paragraph(content, "A portaria confirma passagens já autorizadas."); return; }
        List<Option> students = new ArrayList<>();
        for (JSONObject student : items("students")) {
            if (student.optBoolean("active")) students.add(new Option(student.optString("id"), student.optString("name") + " · " + className(student.optString("classId"))));
        }
        if (students.isEmpty()) { paragraph(content, "Nenhum aluno disponível. A gestão precisa cadastrar e vincular a turma."); return; }
        Ui.Picker student = ui.new Picker(content, "Aluno", students, "");
        Ui.Picker type = ui.new Picker(content, "Destino", List.of(new Option("bathroom", "Banheiro"), new Option("office", "Secretaria"), new Option("exit", "Saída do colégio")), "bathroom");
        EditText duration = ui.number(content, "Tempo previsto em minutos", settings().optInt("duration", 10));
        LinearLayout exit = ui.card(AMBER_BG);
        EditText guardian = ui.field(exit, "Responsável pela retirada", "Nome do responsável", "", TEXT, 100);
        EditText reference = ui.field(exit, "Referência da autorização", "Ex.: protocolo da coordenação", "", TEXT, 100);
        exit.addView(ui.text("A portaria confere o responsável e a autorização no momento da saída.", 13, AMBER, false));
        exit.setVisibility(View.GONE);
        ui.add(content, exit, 0);
        type.onChange(() -> exit.setVisibility(type.id().equals("exit") ? View.VISIBLE : View.GONE));
        CheckBox priority = check("Prioridade para necessidade urgente", false);
        ui.add(content, priority, 8);
        paragraph(content, "A prioridade permite ultrapassar o limite de circulação e fica registrada na auditoria.");
        ui.add(content, ui.button("Confirmar autorização", true, () -> {
            if (student.id().isEmpty()) { alert("Selecione o aluno."); return; }
            int minutes = integer(duration);
            if (minutes < 3 || minutes > 120) { alert("Informe de 3 a 120 minutos."); return; }
            if (type.id().equals("exit") && (value(guardian).trim().length() < 3 || value(reference).trim().length() < 3)) { alert("Informe o responsável e a referência da autorização."); return; }
            hideKeyboard();
            JSONObject payload = obj("studentId", student.id(), "type", type.id(), "minutes", minutes, "priority", priority.isChecked(),
                    "guardian", type.id().equals("exit") ? value(guardian) : "", "reference", type.id().equals("exit") ? value(reference) : "");
            verified("approve", payload, "pass/issue", response -> {
                JSONObject pass = response.optJSONObject("pass");
                toast(pass.optString("status").equals("pending") ? "Encaminhada à coordenação." : "Autorização registrada.");
                call("state", obj(), updated -> { data = updated; passDetail(pass); });
            });
        }), 14);
    }

    private void gate() {
        LinearLayout content = layout(true);
        title(content, "Leitor de passagens", "Confira a autorização antes de registrar a movimentação.");
        if (!gateNotice.isEmpty()) ui.add(content, ui.badge(gateNotice, SOFT, DARK), 5);
        LinearLayout reader = ui.card(DARK);
        TextView overline = ui.eyebrow("NFC DO APARELHO");
        overline.setTextColor(0xffefebe9);
        reader.addView(overline);
        ui.add(reader, ui.text(scan == Scan.READ ? "Aproxime o cartão" : "Confirmar por aproximação", 20, WHITE, true), 11);
        ui.add(reader, ui.text(nfc == null ? "Este aparelho pode usar o código manual." : "Aproxime a etiqueta NDEF vinculada ao aluno.", 14, 0xffefebe9, false), 8);
        ui.add(reader, ui.button(scan == Scan.READ ? "Parar leitura" : "Ativar leitor NFC", false, () -> {
            if (scan == Scan.READ) stopReader(); else if (!startReader(Scan.READ)) return;
            gate();
        }), 13);
        ui.add(content, reader, 12);
        if (settings().optBoolean("manual")) {
            heading(content, "Confirmar por código");
            EditText code = ui.field(content, "Código da passagem", "PE-XXXXXXXX", "code".equals(lookupMethod) && lookupValue != null ? lookupValue : "",
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 30);
            ui.add(content, ui.button("Consultar autorização", false, () -> { hideKeyboard(); lookup("code", value(code)); }), 0);
        } else paragraph(content, "A administração configurou a confirmação apenas por NFC.");
        if (foundPass != null) {
            LinearLayout card = ui.card(WHITE);
            JSONObject pass = foundPass;
            card.addView(ui.text(pass.optString("student"), 20, INK, true));
            ui.add(card, ui.text(pass.optString("className") + " · " + typeLabel(pass.optString("type")), 14, MUTED, false), 8);
            boolean exit = pass.optString("type").equals("exit");
            boolean returning = pass.optString("status").equals("out");
            CheckBox guardian = null;
            if (exit) {
                ui.add(card, ui.text("Responsável  " + pass.optString("guardian") + "\nReferência  " + pass.optString("reference"), 13, MUTED, false), 10);
                guardian = check("Conferi o responsável presente e a autorização.", false);
                ui.add(card, guardian, 8);
            }
            CheckBox confirmed = guardian;
            boolean waiting = returning && pass.optLong("unlockAt") > now();
            if (waiting) paragraph(card, "Conclusão liberada em " + duration(pass.optLong("unlockAt") - now()) + ". Atualize a consulta após os cinco minutos.");
            var confirmButton = ui.button(returning ? "Registrar conclusão" : "Validar saída", true, () -> {
                if (confirmed != null && !confirmed.isChecked()) { alert("Confirme a conferência do responsável."); return; }
                call("gate/confirm", obj("method", lookupMethod, "value", lookupValue, "passId", pass.optString("id"),
                        "direction", returning ? "return" : "out", "guardianConfirmed", confirmed != null), result -> {
                    foundPass = null;
                    lookupValue = null;
                    gateNotice = returning ? "Retorno registrado" : "Saída registrada";
                    reload("gate");
                });
            });
            confirmButton.setEnabled(!waiting);
            ui.add(card, confirmButton, 13);
            ui.add(content, card, 15);
        }
    }

    private void lookup(String method, String value) {
        if (value.trim().length() < 5) { alert("Informe o código exibido na autorização."); return; }
        stopReader();
        foundPass = null;
        gateNotice = "";
        if (screen.equals("gate")) gate();
        call("gate/lookup", obj("method", method, "value", value.trim()), result -> {
            lookupMethod = method;
            lookupValue = value.trim();
            foundPass = result.optJSONObject("pass");
            gate();
        });
    }

    private boolean startReader(Scan mode) {
        if (busy) return false;
        if (nfc == null) { alert("Este aparelho não tem leitor NFC. Use o código da passagem."); return false; }
        if (!nfc.isEnabled()) {
            new AlertDialog.Builder(this).setTitle("NFC desativado").setMessage("Ative o NFC nas configurações do Android ou use o código.")
                    .setPositiveButton("Abrir configurações", (d, w) -> startActivity(new Intent(android.provider.Settings.ACTION_NFC_SETTINGS)))
                    .setNegativeButton("Voltar", null).show();
            return false;
        }
        scan = mode;
        enableReader();
        return scan != Scan.OFF;
    }

    private void enableReader() {
        if (!foreground || scan == Scan.OFF || nfc == null) return;
        Scan mode = scan;
        JSONObject ticket = cardTicket;
        int epoch = ++scanEpoch;
        try {
            nfc.enableReaderMode(this, tag -> processTag(tag, mode, ticket, epoch),
                    NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B |
                    NfcAdapter.FLAG_READER_NFC_F | NfcAdapter.FLAG_READER_NFC_V, null);
        } catch (RuntimeException error) { scan = Scan.OFF; alert("O Android não conseguiu ativar o leitor NFC."); }
    }

    private void processTag(Tag tag, Scan mode, JSONObject ticket, int epoch) {
        if (epoch != scanEpoch || !scanningTag.compareAndSet(false, true)) return;
        try {
            String value;
            if (mode == Scan.WRITE && ticket != null) {
                value = ticket.optString("tag");
                SchoolNfc.write(tag, value);
            } else value = SchoolNfc.read(tag);
            runOnUiThread(() -> {
                if (epoch != scanEpoch || isDestroyed()) return;
                stopReader();
                if (mode == Scan.WRITE) { cardWritten = true; finishCard(); }
                else lookup("nfc", value);
            });
        } catch (Exception error) {
            runOnUiThread(() -> { if (epoch == scanEpoch && !isDestroyed()) toast(error.getMessage() == null ? "Falha ao ler a etiqueta." : error.getMessage()); });
        } finally { scanningTag.set(false); }
    }

    private void stopReader() { scan = Scan.OFF; pauseReader(); }
    private void pauseReader() {
        ++scanEpoch;
        if (nfc != null) { try { nfc.disableReaderMode(this); } catch (RuntimeException ignored) { } }
    }
    @Override protected void onResume() { super.onResume(); foreground = true; enforceIdle(); enableReader(); }
    @Override public void onUserInteraction() { super.onUserInteraction(); lastInteraction = SystemClock.elapsedRealtime(); }
    private void enforceIdle() {
        if (!busy && session != null && SystemClock.elapsedRealtime() - lastInteraction >= settings().optInt("idle", 20) * 60_000L) {
            logout();
            if (foreground) toast("Sessão encerrada por inatividade.");
        }
    }
    @Override protected void onPause() { foreground = false; pauseReader(); super.onPause(); }
    @Override protected void onDestroy() {
        stopReader();
        if (biometric != null) biometric.cancel();
        main.removeCallbacks(idleGuard);
        main.removeCallbacks(ticker);
        worker.shutdownNow();
        super.onDestroy();
    }

    private void management() {
        LinearLayout content = layout(true);
        title(content, manages() ? "Gestão escolar" : "Minha conta", roleLabel(role()) + " · " + connectionLabel());
        if (role().equals("admin")) {
            tile(content, "Professores e biometria", "Adicione professores, suspenda acessos e revogue vínculos biométricos.", "staff");
            tile(content, "Regras e segurança", "Validade, limites, biometria, sessão e retenção.", "settings");
        }
        if (manages()) {
            tile(content, "Turmas, alunos e cartões", "Vincule professores e grave cartões NFC.", "directory");
            tile(content, "Auditoria", "Consulte os registros e exporte um CSV.", "audit");
        }
        tile(content, "Minha segurança", "Cadastre a biometria deste aparelho e altere a senha.", "security");
        ui.add(content, ui.button("Sair da conta", false, this::logout), 18);
    }

    private void staff() {
        if (!role().equals("admin")) { navigate("manage"); return; }
        LinearLayout content = layout(true);
        back(content, () -> navigate("manage"));
        title(content, "Professores e biometria", "O professor cadastra a digital no próprio aparelho. O ADM gerencia os vínculos.");
        paragraph(content, "Para adicionar um vínculo, o professor entra em Sou professor e abre Conta → Minha segurança no próprio aparelho. Aqui você pode revogar o vínculo ou retirar o professor da equipe ativa.");
        ui.add(content, ui.button("+  Cadastrar profissional", true, this::staffForm), 2);
        for (JSONObject member : items("staff")) {
            LinearLayout card = ui.card(WHITE);
            card.addView(ui.text(member.optString("name"), 16, INK, true));
            ui.add(card, ui.text("@" + member.optString("username") + " · " + roleLabel(member.optString("role")), 13, MUTED, false), 6);
            ui.add(card, ui.text(member.optBoolean("active") ? (member.optBoolean("changePassword") ? "Senha temporária" : "Acesso ativo") : "Acesso suspenso", 12, DARK, true), 6);
            if (!member.optString("id").equals(user.optString("id"))) {
                boolean active = member.optBoolean("active");
                ui.add(card, ui.button(active ? "Suspender acesso" : "Reativar acesso", false, () -> verified("staff-state",
                        obj("id", member.optString("id"), "active", !active), "admin/staff-state", result -> reload("staff"))), 11);
                ui.add(card, ui.button("Redefinir senha e revogar chaves", false, () -> resetStaff(member)), 8);
            }
            JSONArray keys = member.optJSONArray("keyIds");
            int keyCount = keys == null ? 0 : keys.length();
            ui.add(card, ui.text(keyCount + " vínculo(s) biométrico(s)", 13, MUTED, false), 10);
            if (keys != null) for (int i = 0; i < keys.length(); i++) {
                String key = keys.optString(i);
                ui.add(card, ui.button("Revogar vínculo " + (i + 1), false, () -> verified("key-revoke",
                        obj("userId", member.optString("id"), "keyId", key), "admin/key-revoke", result -> reload("staff"))), 7);
            }
            ui.add(content, card, 10);
        }
    }

    private void staffForm() {
        screen = "staffForm";
        LinearLayout content = layout(true);
        back(content, () -> navigate("staff"));
        title(content, "Cadastrar profissional", "A primeira entrada exige trocar a senha temporária.");
        EditText name = ui.field(content, "Nome", "Nome do profissional", "", TEXT, 80);
        EditText username = ui.field(content, "Usuário", "Ex.: professora.ana", "", USERNAME, 80);
        Ui.Picker role = ui.new Picker(content, "Perfil", List.of(new Option("teacher", "Professor"), new Option("gate", "Portaria"),
                new Option("coord", "Coordenação"), new Option("admin", "Administrador")), "teacher");
        EditText password = ui.password(content, "Senha temporária · mínimo de 12 caracteres");
        ui.add(content, ui.button("Verificar e cadastrar", true, () -> {
            hideKeyboard();
            verified("staff", obj("name", value(name), "username", value(username), "role", role.id(), "password", value(password)),
                    "admin/staff", result -> { toast("Profissional cadastrado."); reload("staff"); });
        }), 0);
    }

    private void resetStaff(JSONObject member) {
        promptPassword("Redefinir acesso", "As sessões e chaves deste profissional serão revogadas. Digite uma senha temporária de 12 ou mais caracteres.", password ->
                verified("staff-reset", obj("id", member.optString("id"), "password", password), "admin/staff-reset", result -> {
                    toast("Acesso redefinido."); reload("staff");
                }));
    }

    private void directory() {
        if (!manages()) { navigate("manage"); return; }
        LinearLayout content = layout(true);
        back(content, () -> navigate("manage"));
        title(content, "Turmas e alunos", "Organize a circulação por turma e o vínculo dos cartões.");
        LinearLayout add = ui.row();
        ui.weight(add, ui.button("+  Turma", true, () -> classForm(null)), 0);
        ui.weight(add, ui.button("+  Aluno", false, () -> studentForm(null)), 10);
        ui.add(content, add, 4);
        heading(content, "Turmas");
        for (JSONObject c : items("classes")) {
            JSONObject teacher = find("staff", c.optString("teacherId"));
            tileAction(content, c.optString("name"), c.optString("shift") + " · " + (teacher == null ? "Sem professor vinculado" : teacher.optString("name")), () -> classForm(c));
        }
        if (items("classes").isEmpty()) paragraph(content, "Crie uma turma para cadastrar os alunos.");
        heading(content, "Alunos");
        for (JSONObject s : items("students")) {
            String suffix = s.optBoolean("active") ? (s.optBoolean("card") ? "NFC vinculado" : "Sem cartão") : "Desativado";
            tileAction(content, s.optString("name"), className(s.optString("classId")) + " · " + s.optString("enrollment") + " · " + suffix, () -> studentForm(s));
        }
        if (items("students").isEmpty()) paragraph(content, "Nenhum aluno cadastrado.");
    }

    private void classForm(JSONObject current) {
        screen = "classForm";
        LinearLayout content = layout(true);
        back(content, () -> navigate("directory"));
        title(content, current == null ? "Cadastrar turma" : "Editar turma", "O professor só consulta as turmas vinculadas ao seu perfil.");
        EditText name = ui.field(content, "Nome da turma", "Ex.: 3º ano A", field(current, "name"), TEXT, 55);
        List<Option> shifts = new ArrayList<>();
        for (String shift : PasseEngine.CLASS_SHIFTS) shifts.add(new Option(shift, shift));
        Ui.Picker shift = ui.new Picker(content, "Turno", shifts, current == null ? "Manhã" : current.optString("shift"));
        List<Option> teachers = new ArrayList<>();
        teachers.add(new Option("", "Sem professor vinculado"));
        for (JSONObject member : items("staff")) {
            if (member.optBoolean("active") && member.optString("role").equals("teacher")) teachers.add(new Option(member.optString("id"), member.optString("name")));
        }
        Ui.Picker teacher = ui.new Picker(content, "Professor responsável", teachers, field(current, "teacherId"));
        ui.add(content, ui.button("Salvar turma", true, () -> {
            hideKeyboard();
            call("admin/class", obj("id", field(current, "id"), "name", value(name), "shift", shift.id(), "teacherId", teacher.id()), result -> reload("directory"));
        }), 0);
    }

    private void studentForm(JSONObject current) {
        screen = "studentForm";
        LinearLayout content = layout(true);
        back(content, () -> navigate("directory"));
        title(content, current == null ? "Cadastrar aluno" : "Editar aluno", "Nome, matrícula e turma identificam a passagem.");
        List<Option> classes = new ArrayList<>();
        for (JSONObject c : items("classes")) classes.add(new Option(c.optString("id"), c.optString("name")));
        if (classes.isEmpty()) { paragraph(content, "Cadastre uma turma antes de adicionar alunos."); return; }
        EditText name = ui.field(content, "Nome", "Nome do aluno", field(current, "name"), TEXT, 90);
        EditText enrollment = ui.field(content, "Matrícula", "Número ou código escolar", field(current, "enrollment"), InputType.TYPE_CLASS_TEXT, 35);
        Ui.Picker classroom = ui.new Picker(content, "Turma", classes, field(current, "classId"));
        CheckBox active = check("Cadastro ativo", current == null || current.optBoolean("active"));
        ui.add(content, active, 0);
        ui.add(content, ui.button("Salvar aluno", true, () -> {
            if (classroom.id().isEmpty()) { alert("Selecione a turma."); return; }
            hideKeyboard();
            call("admin/student", obj("id", field(current, "id"), "name", value(name), "enrollment", value(enrollment), "classId", classroom.id(),
                    "active", active.isChecked()), result -> reload("directory"));
        }), 10);
        if (current != null && current.optBoolean("active")) ui.add(content, ui.button("Gerenciar cartão NFC", false, () -> {
            cardStudent = current; cardTicket = null; cardWritten = false; cardForm();
        }), 10);
    }

    private void cardForm() {
        screen = "card";
        LinearLayout content = layout(true);
        back(content, () -> navigate("directory"));
        title(content, "Cartão NFC", cardStudent.optString("name") + " · " + cardStudent.optString("enrollment"));
        paragraph(content, "A etiqueta guarda um identificador aleatório. Ela localiza uma autorização ativa, que a equipe confirma no leitor.");
        if (cardTicket != null) {
            if (cardWritten) {
                paragraph(content, "Etiqueta gravada. Confirme o vínculo para ativá-la na base da escola.");
                ui.add(content, ui.button("Confirmar vínculo", true, this::finishCard), 12);
            } else {
                paragraph(content, "Aproxime uma etiqueta NDEF gravável. Retire-a somente após concluir a gravação.");
                ui.add(content, ui.button("Ativar gravação", true, () -> startReader(Scan.WRITE)), 12);
            }
        } else {
            ui.add(content, ui.button("Verificar e gravar cartão", true, () -> {
                if (nfc == null || !nfc.isEnabled()) { alert("Ative o NFC em um aparelho compatível antes de gravar a etiqueta."); return; }
                verified("card", obj("studentId", cardStudent.optString("id"), "revoke", false), "card/prepare", result -> {
                    cardTicket = result;
                    cardWritten = false;
                    cardForm();
                    startReader(Scan.WRITE);
                });
            }), 13);
        }
        if (cardStudent.optBoolean("card") && cardTicket == null) {
            ui.add(content, ui.button("Revogar cartão atual", false, () -> verified("card", obj("studentId", cardStudent.optString("id"), "revoke", true),
                    "card/prepare", result -> { toast("Cartão revogado."); reload("directory"); })), 10);
        }
    }

    private void finishCard() {
        if (cardTicket == null || !cardWritten) return;
        cardForm();
        call("card/finish", obj("ticket", cardTicket.optString("ticket"), "tag", cardTicket.optString("tag")), result -> {
            cardTicket = null;
            cardWritten = false;
            toast("Cartão vinculado.");
            reload("directory");
        });
    }

    private void settingsForm() {
        if (!role().equals("admin")) { navigate("manage"); return; }
        LinearLayout content = layout(true);
        back(content, () -> navigate("manage"));
        title(content, "Regras e segurança", "As regras valem para todos os perfis desta base.");
        JSONObject s = settings();
        paragraph(content, PasseEngine.SCHOOL + " · Campo Largo");
        paragraph(content, "O início é validado pela equipe de apoio. A conclusão do banheiro fica disponível após cinco minutos.");
        heading(content, "Circulação");
        EditText validity = ui.number(content, "Validade para confirmar saída · 1 a 30 min", s.optInt("validity"));
        EditText duration = ui.number(content, "Tempo previsto padrão · 3 a 120 min", s.optInt("duration"));
        EditText classLimit = ui.number(content, "Autorizações simultâneas por turma · 1 a 30", s.optInt("classLimit"));
        EditText bathroomLimit = ui.number(content, "Capacidade de banheiro · 1 a 100", s.optInt("bathroomLimit"));
        CheckBox manual = check("Permitir confirmação por código", s.optBoolean("manual"));
        ui.add(content, manual, 0);
        heading(content, "Proteção de acesso");
        CheckBox requireBio = check("Exigir biometria nas autorizações", s.optBoolean("requireBiometric"));
        ui.add(content, requireBio, 0);
        paragraph(content, "Cada professor precisa cadastrar sua biometria antes de autorizar quando a regra estiver ativa.");
        EditText attempts = ui.number(content, "Tentativas incorretas · 3 a 10", s.optInt("attempts"));
        EditText lock = ui.number(content, "Bloqueio após falhas · 1 a 60 min", s.optInt("lock"));
        EditText idle = ui.number(content, "Encerrar sessão sem atividade · 5 a 120 min", s.optInt("idle"));
        EditText retention = ui.number(content, "Retenção de passagens encerradas · 7 a 365 dias", s.optInt("retention"));
        ui.add(content, ui.button("Verificar e salvar regras", true, () -> {
            hideKeyboard();
            JSONObject payload = obj("school", PasseEngine.SCHOOL, "validity", integer(validity), "duration", integer(duration),
                    "classLimit", integer(classLimit), "bathroomLimit", integer(bathroomLimit), "attempts", integer(attempts),
                    "lock", integer(lock), "idle", integer(idle), "retention", integer(retention),
                    "manual", manual.isChecked(), "requireBiometric", requireBio.isChecked());
            verified("settings", payload, "admin/settings", result -> { toast("Regras atualizadas."); reload("settings"); });
        }), 0);
        ui.add(content, ui.button("Aplicar retenção salva", false, () -> new AlertDialog.Builder(this).setTitle("Aplicar retenção")
                .setMessage("Remove do histórico as passagens encerradas há mais de " + s.optInt("retention") + " dias. A auditoria será preservada.")
                .setNegativeButton("Cancelar", null).setPositiveButton("Continuar", (d, w) -> verified("retention", obj(), "admin/retention", result -> {
                    toast(result.optInt("removed") + " passagens removidas."); reload("settings");
                })).show()), 12);
    }

    private void audit() {
        if (!manages()) { navigate("manage"); return; }
        LinearLayout content = layout(true);
        back(content, () -> navigate("manage"));
        title(content, "Auditoria", "Últimas 200 ações registradas nesta base.");
        ui.add(content, ui.button("Exportar auditoria em CSV", true, () -> call("audit/export", obj(), result -> {
            pendingExport = result.optString("csv");
            Intent document = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/csv").addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_TITLE, "Passe-Escolar-Auditoria.csv");
            startActivityForResult(document, EXPORT);
        })), 4);
        for (JSONObject entry : items("audit")) {
            LinearLayout card = ui.card(WHITE);
            card.addView(ui.text(entry.optString("action"), 15, INK, true));
            ui.add(card, ui.text(entry.optString("actor") + " · " + date(entry.optLong("time")), 12, MUTED, false), 6);
            ui.add(card, ui.text(entry.optString("detail"), 13, MUTED, false), 6);
            ui.add(content, card, 8);
        }
        ui.add(content, ui.button("Atualizar auditoria", false, () -> reload("audit")), 12);
    }

    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request != EXPORT) return;
        String csv = pendingExport;
        pendingExport = null;
        if (result != RESULT_OK || intent == null || intent.getData() == null || csv == null) return;
        work(() -> {
            try (var output = getContentResolver().openOutputStream(intent.getData(), "wt")) {
                if (output == null) throw new java.io.IOException("Não foi possível abrir o arquivo.");
                output.write(csv.getBytes(StandardCharsets.UTF_8));
            }
            return true;
        }, done -> toast("Auditoria exportada."));
    }

    private void security() {
        LinearLayout content = layout(true);
        back(content, () -> navigate("manage"));
        title(content, "Minha segurança", "Verifique a identidade para autorizar passagens.");
        LinearLayout card = ui.card(SOFT);
        card.addView(ui.text(registeredKey.isEmpty() ? "Biometria neste aparelho" : "Biometria cadastrada", 19, DARK, true));
        ui.add(card, ui.text("O Android usa a biometria configurada no aparelho para assinar cada confirmação. A escola recebe a assinatura e a chave pública.", 14, MUTED, false), 9);
        ui.add(card, ui.button("Cadastrar biometria", true, this::enrollBiometric), 13);
        ui.add(content, card, 4);
        ui.add(content, ui.button("Alterar senha pessoal", false, () -> passwordForm(false)), 12);
        paragraph(content, "Cadastre biometria no seu aparelho pessoal. Em celulares compartilhados, use a senha pessoal quando a política da escola permitir.");
    }

    private void enrollBiometric() {
        if (!DeviceSecurity.available(this)) {
            new AlertDialog.Builder(this).setTitle("Biometria indisponível").setMessage("Configure uma impressão digital ou biometria forte compatível no Android.")
                    .setPositiveButton("Configurações", (d, w) -> startActivity(new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)))
                    .setNegativeButton("Voltar", null).show();
            return;
        }
        promptPassword("Cadastrar biometria", "Confirme sua senha pessoal para vincular a chave deste aparelho.", password -> {
            String alias = keyAlias();
            SchoolApi selected = api;
            String token = session;
            work(() -> {
                String publicKey = DeviceSecurity.publicKey(alias, true);
                return selected.call("keys/options", token, obj("password", password, "publicKey", publicKey));
            }, challenge -> sign(challenge.optString("message"), signature -> call("keys/register", obj("id", challenge.optString("id"), "signature", signature), result -> {
                toast("Biometria cadastrada."); reload("security");
            }), true));
        });
    }

    private void verified(String kind, JSONObject payload, String route, Consumer<JSONObject> completed) {
        if (busy) return;
        boolean canUseBio = !registeredKey.isEmpty() && DeviceSecurity.available(this);
        boolean mandatory = kind.equals("student-approve") || settings().optBoolean("requireBiometric") && Set.of("approve", "resolve").contains(kind);
        Consumer<String> useProof = proof -> call(route, obj("payload", payload, "proof", proof), completed);
        Runnable useBio = () -> call("verify/options", obj("kind", kind, "payload", payload, "keyId", registeredKey), challenge ->
                sign(challenge.optString("message"), signature -> call("verify/biometric", obj("id", challenge.optString("id"), "kind", kind,
                        "payload", payload, "signature", signature), result -> useProof.accept(result.optString("proof"))), false));
        Runnable usePassword = () -> promptPassword("Confirmar com senha", "A confirmação vale para esta operação.", password ->
                call("verify/password", obj("kind", kind, "payload", payload, "password", password), result -> useProof.accept(result.optString("proof"))));
        if (mandatory && !canUseBio) { alert("Esta ficha exige biometria. Abra Minha segurança no seu acesso e cadastre este aparelho."); return; }
        if (!canUseBio) { usePassword.run(); return; }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Confirme sua identidade")
                .setMessage("A verificação vale para esta operação.").setPositiveButton("Biometria", (d, w) -> useBio.run()).setNegativeButton("Cancelar", null);
        if (!mandatory) dialog.setNeutralButton("Usar senha", (d, w) -> usePassword.run());
        dialog.show();
    }

    private void sign(String message, Consumer<String> completed, boolean enrolling) {
        try {
            biometric = DeviceSecurity.sign(this, keyAlias(), message, signature -> {
                biometric = null;
                if (!isDestroyed() && session != null) completed.accept(signature);
            }, error -> {
                biometric = null;
                if (!isDestroyed()) toast(error);
            });
        } catch (KeyPermanentlyInvalidatedException error) {
            try { DeviceSecurity.removeKey(keyAlias()); } catch (Exception ignored) { }
            registeredKey = "";
            alert(enrolling ? "A biometria do aparelho mudou. Toque novamente em Cadastrar biometria." : "A biometria do aparelho mudou. Cadastre-a novamente em Segurança.");
        } catch (Exception error) { alert("Não foi possível iniciar a biometria deste aparelho."); }
    }

    private void refreshKey() {
        registeredKey = "";
        if (user == null) return;
        try {
            String key = DeviceSecurity.publicKey(keyAlias(), false);
            if (key.isEmpty()) return;
            String id = PasseEngine.digest(key);
            JSONArray keys = user.optJSONArray("keyIds");
            if (keys == null) return;
            for (int i = 0; i < keys.length(); i++) if (keys.optString(i).equals(id)) { registeredKey = id; return; }
        } catch (Exception ignored) { }
    }
    private String keyAlias() { return DeviceSecurity.alias(user.optString("id")); }

    private void promptPassword(String title, String message, Consumer<String> accept) {
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(23), ui.dp(8), ui.dp(23), 0);
        ui.add(content, ui.text(message, 14, MUTED, false), 5);
        ui.space(content, 16);
        EditText password = ui.password(content, "Senha pessoal");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(content).setNegativeButton("Cancelar", null)
                .setPositiveButton("Confirmar", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (value(password).isEmpty()) { password.setError("Informe a senha."); return; }
            String secret = value(password);
            password.setText("");
            dialog.dismiss();
            accept.accept(secret);
        }));
        dialog.show();
    }

    private LinearLayout layout(boolean signedIn) {
        elapsedLabels.clear();
        LinearLayout root = ui.column();
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
            return insets;
        });
        {
            LinearLayout top = ui.row();
            top.setBackgroundColor(WHITE);
            top.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(10));
            ImageView logo = new ImageView(this);
            logo.setImageResource(R.drawable.ic_passe);
            top.addView(logo, new LinearLayout.LayoutParams(ui.dp(33), ui.dp(33)));
            TextView brand = ui.text(APP_NAME, 15, PRIMARY, true);
            LinearLayout.LayoutParams title = new LinearLayout.LayoutParams(0, -2, 1);
            title.setMarginStart(ui.dp(9));
            top.addView(brand, title);
            top.addView(ui.badge(testing() ? "Teste" : address.isEmpty() ? "Local" : "Servidor", SOFT, DARK));
            root.addView(top);
            ui.horizontalDivider(root);
        }
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, ui.dp(3)));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(18), ui.dp(15), ui.dp(18), ui.dp(24));
        content.setFocusableInTouchMode(true);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (signedIn) {
            ui.horizontalDivider(root);
            LinearLayout bottom = ui.row();
            bottom.setBackgroundColor(WHITE);
            bottom.setPadding(ui.dp(7), ui.dp(6), ui.dp(7), ui.dp(6));
            navButton(bottom, "Início", "home", screen.equals("home"));
            navButton(bottom, "Passes", "passes", Set.of("passes", "issue", "passDetail").contains(screen));
            navButton(bottom, "Leitor", "gate", screen.equals("gate"));
            navButton(bottom, manages() ? "Gestão" : "Conta", "manage", Set.of("manage", "staff", "staffForm", "directory", "classForm", "studentForm", "settings", "audit", "security", "card", "password").contains(screen));
            root.addView(bottom);
        }
        setContentView(root);
        root.requestApplyInsets();
        content.requestFocus();
        return content;
    }

    private void navButton(LinearLayout row, String label, String destination, boolean selected) {
        var button = ui.button(label, selected, () -> {
            if (destination.equals("gate")) { foundPass = null; lookupValue = null; gateNotice = ""; }
            navigate(destination);
        });
        button.setTextSize(12);
        button.setSelected(selected);
        ui.weight(row, button, 5);
    }
    private void back(LinearLayout content, Runnable action) {
        TextView back = ui.text("‹  Voltar", 15, PRIMARY, true);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setMinHeight(ui.dp(44));
        back.setOnClickListener(v -> { if (!busy) action.run(); });
        back.setFocusable(true);
        content.addView(back);
    }
    private void title(LinearLayout content, String headline, String subtitle) {
        ui.add(content, ui.text(headline, 26, INK, true), 10);
        ui.add(content, ui.text(subtitle, 14, MUTED, false), 8);
        ui.space(content, 17);
    }
    private void heading(LinearLayout content, String value) { ui.add(content, ui.text(value, 18, INK, true), 21); }
    private void paragraph(LinearLayout content, String value) { ui.add(content, ui.text(value, 14, MUTED, false), 10); }
    private void tile(LinearLayout content, String title, String subtitle, String destination) { tileAction(content, title, subtitle, () -> navigate(destination)); }
    private void tileAction(LinearLayout content, String title, String subtitle, Runnable click) {
        LinearLayout card = ui.card(WHITE);
        LinearLayout header = ui.row();
        header.addView(ui.text(title, 16, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(ui.text("›", 21, PRIMARY, true));
        card.addView(header);
        ui.add(card, ui.text(subtitle, 13, MUTED, false), 6);
        card.setOnClickListener(v -> { if (!busy) click.run(); });
        card.setFocusable(true);
        ui.add(content, card, 10);
    }
    private CheckBox check(String title, boolean enabled) {
        CheckBox checkbox = new CheckBox(this);
        checkbox.setText(title);
        checkbox.setTextColor(INK);
        checkbox.setTextSize(14);
        checkbox.setChecked(enabled);
        checkbox.setMinHeight(ui.dp(46));
        return checkbox;
    }

    private void call(String route, JSONObject request, Consumer<JSONObject> completed) {
        if (api == null) { alert("Selecione um modo de conexão."); return; }
        SchoolApi selected = api;
        String token = session;
        work(() -> selected.call(route, token, request), completed);
    }
    private <T> void work(Callable<T> operation, Consumer<T> done) {
        if (busy || isFinishing() || isDestroyed()) return;
        busy = true;
        if (progress != null) progress.setVisibility(View.VISIBLE);
        worker.submit(() -> {
            T result;
            try { result = operation.call(); }
            catch (Exception error) { runOnUiThread(() -> completeError(error)); return; }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                endWork();
                try { done.accept(result); }
                catch (RuntimeException error) { alert("O aplicativo não conseguiu exibir o resultado. Atualize os dados."); }
            });
        });
    }
    private void completeError(Exception error) {
        if (isDestroyed() || isFinishing()) return;
        endWork();
        if (error instanceof PasseEngine.ApiError && ((PasseEngine.ApiError) error).status == 401 && session != null) {
            clearSession(); entry(); alert("Sessão encerrada. Entre novamente."); return;
        }
        if (error instanceof javax.net.ssl.SSLException) { alert("Conexão HTTPS recusada. Confira o endereço e a impressão digital do certificado."); return; }
        if (error instanceof java.net.SocketTimeoutException || error instanceof java.net.ConnectException || error instanceof java.net.UnknownHostException) {
            alert("Não foi possível alcançar o servidor da escola. Confira a rede, o endereço e a porta."); return;
        }
        String message = error.getMessage();
        alert(message == null || message.length() > 300 ? "Não foi possível concluir a operação." : message);
    }
    private void endWork() { busy = false; if (progress != null) progress.setVisibility(View.GONE); }
    private void logout() {
        if (busy) return;
        SchoolApi selected = api;
        String token = session;
        clearSession();
        entry();
        if (selected != null && token != null) worker.submit(() -> { try { selected.call("logout", token, obj()); } catch (Exception ignored) { } });
    }
    private void clearSession() {
        stopReader();
        if (biometric != null) biometric.cancel();
        session = null; data = null; user = null; registeredKey = ""; foundPass = null;
        lookupValue = null; lookupMethod = null; gateNotice = ""; cardTicket = null; cardStudent = null; cardWritten = false;
        pendingExport = null;
    }
    private void alert(String message) {
        if (!isFinishing() && !isDestroyed()) new AlertDialog.Builder(this).setTitle(Ui.branded(APP_NAME)).setMessage(Ui.branded(message)).setPositiveButton("OK", null).show();
    }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus == null) return;
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        if (manager != null) manager.hideSoftInputFromWindow(focus.getWindowToken(), 0);
    }
    @Override public void onBackPressed() {
        if (busy) return;
        if (session == null) {
            if (screen.equals("entry")) super.onBackPressed(); else entry();
            return;
        }
        switch (screen) {
            case "home": super.onBackPressed(); break;
            case "passDetail": case "issue": navigate("passes"); break;
            case "classForm": case "studentForm": case "card": navigate("directory"); break;
            case "staffForm": navigate("staff"); break;
            case "students": navigate("home"); break;
            case "staff": case "directory": case "settings": case "audit": case "security": navigate("manage"); break;
            case "password": if (user.optBoolean("changePassword")) logout(); else navigate("security"); break;
            default: navigate("home"); break;
        }
    }

    private void teacherStudents() {
        LinearLayout content = layout(true);
        back(content, () -> navigate("home"));
        title(content, "Meus alunos", "Turmas vinculadas e fichas enviadas para você.");
        for (JSONObject student : items("students")) {
            LinearLayout card = ui.card(WHITE);
            card.addView(ui.text(student.optString("name"), 17, INK, true));
            ui.add(card, ui.text("Matrícula " + student.optString("enrollment") + " · " + student.optString("className"), 13, MUTED, false), 7);
            for (JSONObject pass : items("passes")) if (pass.optString("studentId").equals(student.optString("id")) && pass.optString("status").equals("out")) {
                TextView elapsed = ui.text("Fora de sala há " + duration(now() - pass.optLong("departedAt")), 18, PRIMARY, true);
                elapsedLabels.put(elapsed, pass.optLong("departedAt"));
                ui.add(card, elapsed, 10);
            }
            ui.add(content, card, 10);
        }
    }

    private void syncClock(JSONObject response) {
        serverAnchor = response.optLong("serverTime", System.currentTimeMillis());
        elapsedAnchor = SystemClock.elapsedRealtime();
        lastRefresh = elapsedAnchor;
    }

    private long now() {
        return serverAnchor == 0 ? System.currentTimeMillis() : serverAnchor + SystemClock.elapsedRealtime() - elapsedAnchor;
    }

    private static String duration(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return String.format(PT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private void refreshDashboard() {
        lastRefresh = SystemClock.elapsedRealtime();
        call("state", obj(), response -> {
            boolean changed = !response.optJSONArray("passes").toString().equals(data.optJSONArray("passes").toString());
            data = response;
            syncClock(response);
            user = response.optJSONObject("user");
            refreshKey();
            if (changed) navigate(screen);
        });
    }

    private JSONObject settings() { return data == null ? obj() : data.optJSONObject("settings"); }
    private List<JSONObject> items(String name) {
        List<JSONObject> result = new ArrayList<>();
        JSONArray array = data == null ? null : data.optJSONArray(name);
        if (array != null) for (int i = 0; i < array.length(); i++) result.add(array.optJSONObject(i));
        return result;
    }
    private JSONObject find(String name, String id) {
        for (JSONObject item : items(name)) if (id.equals(item.optString("id"))) return item;
        return null;
    }
    private String className(String id) { JSONObject classroom = find("classes", id); return classroom == null ? "Turma" : classroom.optString("name"); }
    private String connectionLabel() {
        if (testing()) return "Ambiente de teste local";
        return address.isEmpty() ? "Base neste aparelho" : "Servidor da escola";
    }
    private String role() { return user == null ? "" : user.optString("role"); }
    private boolean manages() { return Set.of("admin", "coord").contains(role()); }
    private static String roleLabel(String role) {
        return switch (role) { case "admin" -> "Administração"; case "coord" -> "Coordenação"; case "teacher" -> "Professor"; case "gate" -> "Portaria"; default -> "Equipe"; };
    }
    private static String typeLabel(String type) {
        return switch (type) { case "bathroom" -> "Banheiro"; case "office" -> "Secretaria"; case "exit" -> "Saída do colégio"; default -> "Circulação"; };
    }
    private boolean isOpen(JSONObject pass) {
        String status = pass.optString("status");
        return status.equals("awaiting_teacher") || status.equals("pending") || status.equals("out") || (status.equals("approved") && pass.optLong("expiresAt") > now());
    }
    private boolean isAttention(JSONObject pass) {
        return Set.of("pending", "awaiting_teacher").contains(pass.optString("status")) || (pass.optString("status").equals("out") && pass.optLong("returnAt") < now());
    }
    private String statusLabel(JSONObject pass) {
        return switch (pass.optString("status")) {
            case "awaiting_teacher" -> "Pede biometria";
            case "pending" -> "Aguardando";
            case "approved" -> pass.optLong("expiresAt") > now() ? "Autorizada" : "Expirada";
            case "out" -> pass.optLong("returnAt") < now() ? "Retorno atrasado" : "Em circulação";
            case "returned" -> "Retornou";
            case "closed" -> "Saída confirmada";
            case "expired" -> "Expirada";
            case "rejected" -> "Recusada";
            case "cancelled" -> "Cancelada";
            default -> "Registrada";
        };
    }
    private static String value(EditText input) { return input.getText().toString(); }
    private static String field(JSONObject input, String name) { return input == null ? "" : input.optString(name); }
    private static int integer(EditText input) { try { return Integer.parseInt(value(input)); } catch (NumberFormatException error) { return 0; } }
    private static String date(long millis) { return DATE.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())); }
}
