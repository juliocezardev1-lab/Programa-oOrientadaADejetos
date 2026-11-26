package br.com.passeescolar.android;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import br.com.passeescolar.core.PasseEngine;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static br.com.passeescolar.android.Ui.*;
import static br.com.passeescolar.core.PasseEngine.obj;

/** Student access uses a private capability for one form and never exposes the school registry. */
public final class StudentActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Ui ui;
    private SharedPreferences saved;
    private SchoolApi api;
    private JSONObject pass;
    private String access = "";
    private String origin = "";
    private long serverAnchor;
    private long elapsedAnchor;
    private long lastPoll;
    private boolean busy;
    private boolean foreground;
    private boolean pinAttempted;
    private boolean startedLock;
    private TextView timer;
    private TextView availability;
    private Button completeButton;
    private ProgressBar progress;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (isDestroyed()) return;
            if (foreground) {
                updateTimer();
                if (!busy && api != null && pass != null && isActive() && SystemClock.elapsedRealtime() - lastPoll > 10_000) refresh();
            }
            main.postDelayed(this, 1_000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        ui = new Ui(this);
        SharedPreferences connection = getSharedPreferences("connection", MODE_PRIVATE);
        origin = SchoolApi.selectedAddress(connection);
        saved = trackingPreferences(this, origin);
        startedLock = saved.getBoolean("lockOwned", false) && saved.getInt("lockTaskId", -1) == getTaskId();
        if (saved.getString("origin", "").equals(origin)) {
            access = saved.getString("access", "");
            String cached = saved.getString("pass", "");
            if (!cached.isEmpty()) {
                try {
                    pass = new JSONObject(cached);
                    serverAnchor = saved.getLong("serverTime", 0);
                    elapsedAnchor = saved.getLong("elapsedTime", 0);
                    if (SystemClock.elapsedRealtime() < elapsedAnchor) elapsedAnchor = SystemClock.elapsedRealtime();
                } catch (org.json.JSONException error) { pass = null; }
            }
        }
        if (pass == null) layout("Ficha do estudante", "Conectando a " + APP_NAME + "…"); else tracking();
        work(() -> {
            api = SchoolApi.open(this, origin, connection.getString("fingerprint", ""));
            return access.isEmpty() ? api.call("student/options", null, obj()) : api.call("student/status", null, guestData());
        }, result -> {
            if (access.isEmpty()) form(result); else accept(result);
        });
        main.post(ticker);
    }

    private LinearLayout layout(String title, String subtitle) {
        timer = null;
        availability = null;
        completeButton = null;
        LinearLayout root = ui.column();
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(21), ui.dp(22), ui.dp(21), ui.dp(28));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        content.addView(ui.text(APP_NAME, 18, PRIMARY, true));
        ui.add(content, ui.eyebrow(SchoolApi.TEST_ADDRESS.equals(origin) ? "MODO DE TESTE" : "CAMPO LARGO"), 8);
        ui.add(content, ui.text(title, 28, INK, true), 18);
        ui.add(content, ui.text(subtitle, 14, MUTED, false), 10);
        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        ui.add(content, progress, 12);
        ui.space(content, 24);
        setContentView(root);
        root.requestApplyInsets();
        var controller = getWindow().getInsetsController();
        if (controller != null) controller.setSystemBarsAppearance(
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        return content;
    }

    private void form(JSONObject options) {
        LinearLayout content = layout("Sua ida ao banheiro", "Preencha a ficha e peça a autorização do professor.");
        if (!options.optBoolean("initialized")) {
            ui.add(content, ui.text("O ADM precisa ativar o acesso e cadastrar alunos e professores.", 16, INK, false), 0);
            ui.add(content, ui.button("Voltar", false, this::finish), 18);
            return;
        }
        if (options.optJSONArray("classes").length() == 0 || options.optJSONArray("teachers").length() == 0) {
            ui.add(content, ui.text("Aguarde o ADM cadastrar as turmas e os professores para começar.", 16, INK, false), 0);
            ui.add(content, ui.button("Voltar", false, this::finish), 18);
            return;
        }
        EditText name = ui.field(content, "Nome completo", "Como está no cadastro da escola", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 90);
        EditText enrollment = ui.field(content, "Matrícula", "Sua matrícula escolar", "", InputType.TYPE_CLASS_TEXT, 35);
        Ui.Picker classroom = ui.new Picker(content, "Turma", options(options.optJSONArray("classes")), "");
        Ui.Picker teacher = ui.new Picker(content, "Professor que vai autorizar", options(options.optJSONArray("teachers")), "");
        ui.add(content, ui.text("A digital será confirmada pelo professor no próprio acesso. A equipe de apoio valida a saída e a conclusão.", 14, MUTED, false), 6);
        ui.add(content, ui.button("Pedir biometria do professor", true, () -> {
            if (name.getText().toString().trim().length() < 3 || enrollment.getText().toString().trim().length() < 2 || classroom.id().isEmpty() || teacher.id().isEmpty()) {
                alert("Preencha nome, matrícula, turma e professor."); return;
            }
            hideKeyboard();
            if (access.isEmpty()) access = PasseEngine.randomToken(32);
            if (!saved.edit().putString("origin", origin).putString("access", access).commit()) {
                alert("Não foi possível guardar sua ficha neste aparelho. Tente novamente."); return;
            }
            JSONObject request = obj("name", name.getText().toString().trim(), "enrollment", enrollment.getText().toString().trim(),
                    "classId", classroom.id(), "teacherId", teacher.id(), "accessToken", access);
            work(() -> api.call("student/request", null, request), this::accept);
        }), 20);
        if (!access.isEmpty()) ui.add(content, ui.button("Recuperar ficha enviada", false, this::refresh), 12);
        ui.add(content, ui.button("Voltar", false, this::onBackPressed), 12);
    }

    private static List<Ui.Option> options(JSONArray array) {
        List<Ui.Option> result = new ArrayList<>();
        if (array != null) for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            result.add(new Ui.Option(item.optString("id"), item.optString("name")));
        }
        return result;
    }

    private JSONObject guestData() {
        return pass == null ? obj("accessToken", access) : obj("accessToken", access, "requestId", pass.optString("id"));
    }

    private void refresh() {
        lastPoll = SystemClock.elapsedRealtime();
        work(() -> api.call("student/status", null, guestData()), this::accept);
    }

    private void accept(JSONObject result) {
        JSONObject updated = result.optJSONObject("pass");
        boolean changed = pass == null || !updated.optString("status").equals(pass.optString("status"));
        pass = updated;
        serverAnchor = result.optLong("serverTime", System.currentTimeMillis());
        elapsedAnchor = SystemClock.elapsedRealtime();
        lastPoll = elapsedAnchor;
        saved.edit().putString("origin", origin).putString("access", access).putString("pass", pass.toString())
                .putLong("serverTime", serverAnchor).putLong("elapsedTime", elapsedAnchor).apply();
        if (changed || timer == null) tracking(); else updateTimer();
    }

    private void tracking() {
        String status = pass.optString("status");
        LinearLayout content = layout("Sua ficha", pass.optString("student") + " · " + pass.optString("className"));
        LinearLayout card = ui.card(DARK);
        TextView overline = ui.eyebrow("ACOMPANHAMENTO DA AUTORIZAÇÃO");
        overline.setTextColor(0xfff3d9da);
        card.addView(overline);
        ui.add(card, ui.text(statusText(status), 25, WHITE, true), 14);
        ui.add(card, ui.text("Professor(a) " + pass.optString("issuer"), 14, 0xfff3d9da, false), 12);
        ui.add(content, card, 0);
        if (status.equals("awaiting_teacher")) {
            ui.add(content, ui.text("Peça ao professor para abrir o próprio acesso e autorizar sua ficha com biometria.", 16, INK, false), 22);
            ui.add(content, ui.button("Abrir acesso do professor", false, () -> startActivity(new Intent(this, MainActivity.class).putExtra("loginRole", "teacher"))), 16);
        }
        if (status.equals("approved")) {
            ui.add(content, ui.text("Biometria confirmada. Mostre esta tela à equipe de apoio para iniciar a ida ao banheiro.", 16, INK, false), 22);
            ui.add(content, ui.text(pass.optString("code"), 25, PRIMARY, true), 15);
            ui.add(content, ui.button("Equipe de apoio · validar início", true, () -> staffConfirm("out")), 20);
        }
        if (status.equals("out")) {
            ui.add(content, ui.eyebrow("TEMPO FORA DE SALA"), 26);
            timer = ui.text("00:00", 48, PRIMARY, true);
            ui.add(content, timer, 10);
            availability = ui.text("", 15, MUTED, false);
            ui.add(content, availability, 13);
            completeButton = ui.button("Equipe de apoio · concluir ida", true, () -> staffConfirm("return"));
            ui.add(content, completeButton, 24);
            DevicePolicyManager policy = getSystemService(DevicePolicyManager.class);
            boolean kiosk = policy != null && policy.isLockTaskPermitted(getPackageName());
            ui.add(content, ui.text(kiosk ? "Aparelho da escola em modo quiosque durante os cinco minutos." :
                    "A fixação de tela depende da confirmação do Android. Em aparelho pessoal, o sistema permite desafixar.", 13, MUTED, false), 16);
            if (!kiosk) ui.add(content, ui.button("Fixar esta tela", false, () -> { pinAttempted = false; pinScreen(); }), 12);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            updateTimer();
            main.post(this::pinScreen);
        } else {
            releaseScreen();
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (Set.of("approved", "awaiting_teacher").contains(status)) {
            ui.add(content, ui.button("Cancelar minha ficha", false, () -> work(() -> api.call("student/cancel", null, guestData()), this::accept)), 18);
        }
        if (!isActive()) {
            ui.add(content, ui.text(status.equals("returned") ? "A ida foi concluída pela equipe. Você já pode voltar à sala." : "Esta ficha foi encerrada. Procure o professor se precisar de uma nova autorização.", 16, INK, false), 22);
            ui.add(content, ui.button("Nova ficha", true, this::newForm), 20);
        }
        ui.add(content, ui.button("Atualizar acompanhamento", false, this::refresh), 16);
        ui.add(content, ui.button("Voltar ao início", false, this::onBackPressed), 12);
    }

    private void newForm() {
        pass = null;
        access = "";
        saved.edit().clear().apply();
        work(() -> api.call("student/options", null, obj()), this::form);
    }

    private void staffConfirm(String direction) {
        if (busy || api == null) return;
        if (direction.equals("return") && remaining() > 0) { alert("Aguarde os cinco minutos após a validação do início."); return; }
        LinearLayout fields = ui.column();
        fields.setPadding(ui.dp(22), ui.dp(12), ui.dp(22), 0);
        EditText username = ui.field(fields, "Usuário da equipe de apoio", "Usuário cadastrado pelo ADM", "", InputType.TYPE_CLASS_TEXT, 80);
        EditText password = ui.password(fields, "Senha pessoal");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(direction.equals("out") ? "Validar início da ida" : "Concluir ida ao banheiro")
                .setView(fields).setNegativeButton("Cancelar", null).setPositiveButton("Validar", null).create();
        dialog.setOnShowListener(v -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            String name = username.getText().toString().trim();
            String secret = password.getText().toString();
            if (name.isEmpty() || secret.isEmpty()) { password.setError("Informe usuário e senha da equipe."); return; }
            password.setText("");
            dialog.dismiss();
            JSONObject request = obj("accessToken", access, "requestId", pass.optString("id"), "passId", pass.optString("id"), "direction", direction);
            work(() -> {
                JSONObject login = api.call("login", null, obj("username", name, "password", secret));
                String token = login.optString("token");
                try {
                    if (login.getJSONObject("user").optBoolean("changePassword")) throw new PasseEngine.ApiError(403, "Troque sua senha temporária no acesso ADM antes de validar fichas.");
                    return api.call("student/confirm", token, request);
                } finally {
                    try { api.call("logout", token, obj()); } catch (Exception ignored) { }
                }
            }, this::accept);
        }));
        dialog.show();
    }

    private void updateTimer() {
        if (pass == null || !pass.optString("status").equals("out")) return;
        long left = remaining();
        if (timer != null) timer.setText(duration(now() - pass.optLong("departedAt")));
        if (availability != null) availability.setText(left > 0 ? "Conclusão disponível em " + duration(left + 999) : "Cinco minutos concluídos. A equipe de apoio já pode registrar a conclusão.");
        if (completeButton != null) completeButton.setEnabled(!busy && left == 0);
        if (left == 0) releaseScreen();
    }

    private void pinScreen() {
        if (!foreground || pinAttempted || remaining() <= 0) return;
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (keyguard != null && keyguard.isKeyguardLocked()) return;
        pinAttempted = true;
        ActivityManager manager = getSystemService(ActivityManager.class);
        if (manager != null && manager.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE) return;
        try {
            startLockTask();
            startedLock = true;
            saved.edit().putBoolean("lockOwned", true).putInt("lockTaskId", getTaskId()).apply();
        }
        catch (RuntimeException error) { alert("Ative a fixação de tela nas configurações do Android para manter esta ficha aberta."); }
    }

    private void releaseScreen() {
        if (!startedLock) return;
        try { stopLockTask(); } catch (RuntimeException ignored) { }
        startedLock = false;
        saved.edit().remove("lockOwned").remove("lockTaskId").apply();
    }

    static boolean mustResume(Context context) {
        String origin = SchoolApi.selectedAddress(context.getSharedPreferences("connection", MODE_PRIVATE));
        SharedPreferences prefs = trackingPreferences(context, origin);
        if (!prefs.getString("origin", "").equals(origin)) return false;
        try {
            JSONObject cached = new JSONObject(prefs.getString("pass", "{}"));
            long elapsed = Math.max(0, SystemClock.elapsedRealtime() - prefs.getLong("elapsedTime", 0));
            long serverNow = prefs.getLong("serverTime", 0) + elapsed;
            return cached.optString("status").equals("out") && cached.optLong("unlockAt") > serverNow;
        } catch (org.json.JSONException error) { return false; }
    }

    private static SharedPreferences trackingPreferences(Context context, String origin) {
        String file = SchoolApi.TEST_ADDRESS.equals(origin) ? "student-form-test" : "student-form";
        return context.getSharedPreferences(file, MODE_PRIVATE);
    }

    private boolean isActive() { return pass != null && Set.of("awaiting_teacher", "approved", "out").contains(pass.optString("status")); }
    private long now() { return serverAnchor + Math.max(0, SystemClock.elapsedRealtime() - elapsedAnchor); }
    private long remaining() { return pass != null && pass.optString("status").equals("out") ? Math.max(0, pass.optLong("unlockAt") - now()) : 0; }
    private static String duration(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return String.format(new Locale("pt", "BR"), "%02d:%02d", seconds / 60, seconds % 60);
    }
    private static String statusText(String status) {
        return switch (status) {
            case "awaiting_teacher" -> "Aguardando biometria";
            case "approved" -> "Aguardando a equipe";
            case "out" -> "Ida ao banheiro iniciada";
            case "returned" -> "Ida concluída";
            case "expired" -> "Ficha expirada";
            default -> "Ficha encerrada";
        };
    }

    private <T> void work(Callable<T> task, Consumer<T> done) {
        if (busy || isDestroyed() || isFinishing()) return;
        busy = true;
        if (progress != null) progress.setVisibility(View.VISIBLE);
        worker.submit(() -> {
            try {
                T result = task.call();
                main.post(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    busy = false;
                    if (progress != null) progress.setVisibility(View.GONE);
                    done.accept(result);
                    updateTimer();
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    busy = false;
                    if (progress != null) progress.setVisibility(View.GONE);
                    if (error instanceof PasseEngine.ApiError && ((PasseEngine.ApiError) error).status == 403 && pass == null && !access.isEmpty()) {
                        access = "";
                        saved.edit().clear().apply();
                        work(() -> api.call("student/options", null, obj()), this::form);
                    }
                    alert(error.getMessage() == null ? "Não foi possível concluir a operação. Tente atualizar a ficha." : error.getMessage());
                });
            }
        });
    }

    private void hideKeyboard() {
        View focused = getCurrentFocus();
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null && focused != null) keyboard.hideSoftInputFromWindow(focused.getWindowToken(), 0);
    }
    private void alert(String message) { if (!isFinishing()) new AlertDialog.Builder(this).setTitle(Ui.branded(APP_NAME)).setMessage(Ui.branded(message)).setPositiveButton("OK", null).show(); }
    @Override public void onBackPressed() {
        if (remaining() > 0) { Toast.makeText(this, "Aguarde " + duration(remaining() + 999), Toast.LENGTH_LONG).show(); return; }
        super.onBackPressed();
    }
    @Override protected void onResume() { super.onResume(); foreground = true; main.post(this::pinScreen); }
    @Override protected void onPause() { foreground = false; super.onPause(); }
    @Override protected void onDestroy() {
        main.removeCallbacks(ticker);
        worker.shutdownNow();
        super.onDestroy();
    }
}
