package com.silungwe.helperai.ussd;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.silungwe.helperai.R;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdNavigationPlanner;
import com.silungwe.helperai.ussd.core.UssdNodeSnapshot;
import com.silungwe.helperai.ussd.core.UssdOption;
import com.silungwe.helperai.ussd.provider.UssdProvider;
import com.silungwe.helperai.ussd.provider.UssdProviders;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Learning mode, stored menus, history, SIM/network/service selection and prepared requests. */
public class UssdActivity extends AppCompatActivity {

    private interface Pick { void on(int index); }

    private static final int REQ_PERMS = 77;

    private UssdDatabase db;
    private UssdSessionManager session;
    private UssdLearningEngine learning;
    private UssdNavigationEngine navigation;

    private final List<UssdProvider> providers = UssdProviders.all();
    private List<UssdDatabase.ServiceRow> allServices = new ArrayList<>();
    private List<UssdSessionManager.SimInfo> sims = new ArrayList<>();
    private int providerIndex = 0;
    private UssdDatabase.ServiceRow service;
    private UssdSessionManager.SimInfo sim;
    private String pendingDialCode;
    private final List<UssdDatabase.ServiceRow> learnQueue = new ArrayList<>();
    private boolean learnAnyOk;

    private TextView badge, caps, network, simView, serviceView, log, tree, last, live, history, planText;
    private View stop, discover, planPanel;
    private final StringBuilder logText = new StringBuilder();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_ussd);
        db = UssdDatabase.get(this);
        session = new UssdSessionManager(this);
        learning = new UssdLearningEngine(this, db, session);
        navigation = new UssdNavigationEngine(db, session);

        badge = findViewById(R.id.ussdBadge);
        caps = findViewById(R.id.ussdCaps);
        network = findViewById(R.id.ussdNetwork);
        simView = findViewById(R.id.ussdSim);
        serviceView = findViewById(R.id.ussdService);
        log = findViewById(R.id.ussdLog);
        tree = findViewById(R.id.ussdTree);
        last = findViewById(R.id.ussdLast);
        live = findViewById(R.id.ussdLive);
        history = findViewById(R.id.ussdHistory);
        planText = findViewById(R.id.ussdPlanText);
        stop = findViewById(R.id.ussdStop);
        discover = findViewById(R.id.ussdDiscover);
        planPanel = findViewById(R.id.ussdPlanPanel);

        network.setOnClickListener(v -> pickNetwork());
        simView.setOnClickListener(v -> pickSim());
        serviceView.setOnClickListener(v -> pickService());
        findViewById(R.id.ussdAddService).setOnClickListener(v -> addService());
        discover.setOnClickListener(v -> confirmDiscover());
        stop.setOnClickListener(v -> {
            learnQueue.clear();
            learning.stop();
        });
        findViewById(R.id.ussdLiveEnable).setOnClickListener(v -> enableLive());
        findViewById(R.id.ussdClear).setOnClickListener(v -> confirmClear());
        findViewById(R.id.ussdDial).setOnClickListener(v -> openDialer());

        reloadServices();
        refreshSims();
        render();

        String query = getIntent().getStringExtra(UssdVoiceHandler.EXTRA_QUERY);
        if (query != null) runQuery(query);
    }

    @Override
    protected void onResume() {
        super.onResume();
        UssdLiveMonitor mon = UssdLiveMonitor.get(this);
        live.setText(UssdAccessibilityService.stateText(this) + ". " + mon.getLastStatus());
        mon.setListener(status -> live.setText("ON. " + status));
        caps.setText(session.describeCapabilities());
        renderStored();
    }

    @Override
    protected void onPause() {
        super.onPause();
        UssdLiveMonitor.get(this).setListener(null);
    }

    // ------------------------------------------------------------ selection

    private void reloadServices() {
        allServices = db.listServices();
        UssdProvider p = providers.get(providerIndex);
        service = null;
        for (UssdDatabase.ServiceRow s : allServices) {
            if (s.mccMnc.equals(p.mccMnc())) {
                service = s;
                break;
            }
        }
        network.setText(p.displayName());
        serviceView.setText(service == null ? "No service yet: tap Add service" : service.name + "  " + codeText(service.entryCode));
    }

    private void refreshSims() {
        sims = session.listSims();
        sim = null;
        if (!sims.isEmpty()) {
            sim = sims.get(0);
            UssdProvider detected = UssdProviders.forMccMnc(sim.mccMnc);
            if (detected != null) {
                for (int i = 0; i < providers.size(); i++) if (providers.get(i) == detected || providers.get(i).mccMnc().equals(detected.mccMnc())) providerIndex = i;
                reloadServices();
            }
        }
        simView.setText(sim == null ? (session.hasPhoneStatePermission() ? "No SIM found (default SIM will be used)"
                : "Tap to allow SIM info (default SIM will be used)") : sim.toString() + " (" + sim.mccMnc + ")");
    }

    private int subId() {
        return sim == null ? UssdSessionManager.DEFAULT_SIM : sim.subId;
    }

    private void pick(String title, List<String> items, final Pick cb) {
        new AlertDialog.Builder(this, R.style.HelperDialog)
                .setTitle(title)
                .setItems(items.toArray(new String[0]), (d, which) -> cb.on(which))
                .show();
    }

    private void pickNetwork() {
        List<String> names = new ArrayList<>();
        for (UssdProvider p : providers) names.add(p.displayName());
        pick("Network", names, i -> {
            providerIndex = i;
            reloadServices();
            render();
        });
    }

    private void pickSim() {
        if (!session.hasPhoneStatePermission()) {
            askPermissions();
            return;
        }
        if (sims.isEmpty()) {
            Toast.makeText(this, "No active SIM reported.", Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> names = new ArrayList<>();
        for (UssdSessionManager.SimInfo s : sims) names.add(s.toString() + " (" + s.mccMnc + ")");
        pick("SIM", names, i -> {
            sim = sims.get(i);
            simView.setText(names.get(i));
            UssdProvider detected = UssdProviders.forMccMnc(sim.mccMnc);
            if (detected != null) {
                for (int k = 0; k < providers.size(); k++) if (providers.get(k).mccMnc().equals(detected.mccMnc())) providerIndex = k;
                reloadServices();
                render();
            }
        });
    }

    private void pickService() {
        final List<UssdDatabase.ServiceRow> options = new ArrayList<>();
        List<String> names = new ArrayList<>();
        String mcc = providers.get(providerIndex).mccMnc();
        for (UssdDatabase.ServiceRow s : allServices) {
            if (s.mccMnc.equals(mcc)) {
                options.add(s);
                names.add(s.name + "  " + codeText(s.entryCode));
            }
        }
        if (options.isEmpty()) {
            addService();
            return;
        }
        pick("Service", names, i -> {
            service = options.get(i);
            serviceView.setText(names.get(i));
            render();
            if (service.entryCode.startsWith("?")) promptSetCode();
        });
    }

    private static String codeText(String code) {
        return code.startsWith("?") ? "(dial code not set)" : code;
    }

    /** Menus you open by hand are stored without the dialled code; this lets you add it so I can dial them myself. */
    private void promptSetCode() {
        final EditText code = new EditText(this);
        code.setHint("Dial code, e.g. *115#");
        code.setInputType(InputType.TYPE_CLASS_PHONE);
        code.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        LinearLayout box = new LinearLayout(this);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(code, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this, R.style.HelperDialog)
                .setTitle("Dial code for " + service.name)
                .setMessage("I stored these menus while you dialled them yourself. Add the code you dial to let me open them too.")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String c = code.getText().toString().trim();
                    if (!UssdNavigationPlanner.isValidUssdCode(c) || !db.setServiceCode(service.id, c)) {
                        Toast.makeText(this, "Use a plain code like *115# that isn't already listed.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    reloadServices();
                    render();
                })
                .setNegativeButton("Later", null)
                .show();
    }

    private void addService() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText name = new EditText(this);
        name.setHint("Name, e.g. Airtel Money");
        final EditText code = new EditText(this);
        code.setHint("Entry code, e.g. *115#");
        code.setInputType(InputType.TYPE_CLASS_PHONE);
        name.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        code.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        box.addView(name);
        box.addView(code);
        new AlertDialog.Builder(this, R.style.HelperDialog)
                .setTitle("Add service to " + providers.get(providerIndex).displayName())
                .setMessage("Only the entry code. Menus are discovered from the network, never typed in.")
                .setView(box)
                .setPositiveButton("Add", (d, w) -> {
                    String n = name.getText().toString().trim();
                    String c = code.getText().toString().trim();
                    if (n.isEmpty() || !UssdNavigationPlanner.isValidUssdCode(c)) {
                        Toast.makeText(this, "Use a plain code like *115#", Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (!db.addService(providers.get(providerIndex).mccMnc(), n, c)) {
                        Toast.makeText(this, "That service already exists.", Toast.LENGTH_SHORT).show();
                    }
                    reloadServices();
                    render();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ------------------------------------------------------------ permissions

    private void askPermissions() {
        new AlertDialog.Builder(this, R.style.HelperDialog)
                .setTitle("Permissions")
                .setMessage("Call permission: Android requires it for any app to send a USSD request. "
                        + "Phone state: to list your SIMs.\n\nI only use them for USSD requests you start here.")
                .setPositiveButton("Continue", (d, w) -> ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE}, REQ_PERMS))
                .setNegativeButton("Not now", null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_PERMS) {
            refreshSims();
            caps.setText(session.describeCapabilities());
        }
    }

    // ------------------------------------------------------------ learning

    private void confirmDiscover() {
        if (service == null) {
            addService();
            return;
        }
        if (!session.hasCallPermission()) {
            askPermissions();
            return;
        }
        new AlertDialog.Builder(this, R.style.HelperDialog)
                .setTitle("Discover " + service.name + "?")
                .setMessage("I will read every service listed for " + providers.get(providerIndex).displayName()
                        + ", one at a time, using menu shortcuts from your SIM, and note every option I find, "
                        + "including inside Send money, Withdraw and Airtime.\n\n"
                        + "I only press menu numbers. I stop at the first screen that asks for a number, an amount, "
                        + "a PIN or a confirmation, and I never open Confirm, Reverse, Loan, Subscribe or PIN-change options.\n\n"
                        + "Your operator's normal USSD rules and charges apply.")
                .setPositiveButton("Start", (d, w) -> startLearning())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void startLearning() {
        logText.setLength(0);
        learnQueue.clear();
        learnAnyOk = false;
        String mcc = providers.get(providerIndex).mccMnc();
        if (UssdNavigationPlanner.isValidUssdCode(service.entryCode)) learnQueue.add(service);
        for (UssdDatabase.ServiceRow s : allServices) {
            if (s.mccMnc.equals(mcc) && s.id != service.id && UssdNavigationPlanner.isValidUssdCode(s.entryCode)) learnQueue.add(s);
        }
        if (learnQueue.isEmpty()) {
            Toast.makeText(this, "Set a dial code for this service first.", Toast.LENGTH_LONG).show();
            return;
        }
        discover.setVisibility(View.GONE);
        stop.setVisibility(View.VISIBLE);
        learnNext();
    }

    private void learnNext() {
        if (learnQueue.isEmpty()) {
            setBadge(learnAnyOk ? "MENU DISCOVERED" : "SESSION FAILED");
            discover.setVisibility(View.VISIBLE);
            stop.setVisibility(View.GONE);
            render();
            return;
        }
        final UssdDatabase.ServiceRow svc = learnQueue.remove(0);
        setBadge("LEARNING");
        logText.append("\n== ").append(svc.name).append(' ').append(codeText(svc.entryCode)).append(" ==\n");
        learning.start(svc, subId(), new UssdLearningEngine.Listener() {
            @Override
            public void onProgress(String line, String b) {
                logText.append(line).append('\n');
                log.setText(logText.toString());
                setBadge(b);
                renderStored();
            }

            @Override
            public void onFinished(String summary, boolean ok) {
                logText.append(summary).append('\n');
                log.setText(logText.toString());
                if (ok) learnAnyOk = true;
                render();
                log.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        learnNext();
                    }
                }, 4000);
            }
        });
    }

    private void confirmClear() {
        new AlertDialog.Builder(this, R.style.HelperDialog)
                .setTitle("Clear learned data?")
                .setMessage("Removes every learned menu and the history. Your services list stays.")
                .setPositiveButton("Clear", (d, w) -> {
                    db.clearLearned();
                    logText.setLength(0);
                    log.setText("");
                    planPanel.setVisibility(View.GONE);
                    setBadge("UNVERIFIED");
                    render();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void enableLive() {
        new AlertDialog.Builder(this, R.style.HelperDialog)
                .setTitle("Live reading")
                .setMessage("This uses Android Accessibility to read the text of the phone's USSD pop-up so I can recognise "
                        + "menus you open yourself.\n\nIt is read-only: it never taps or types, and it skips every input field, "
                        + "so PIN boxes are never read. Find \"Helper AI USSD reader\" in the list and turn it on.")
                .setPositiveButton("Open settings", (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .setNeutralButton("Battery settings", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (RuntimeException e) {
                        startActivity(new Intent(Settings.ACTION_SETTINGS));
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ------------------------------------------------------------ prepared requests (voice or typed)

    private void runQuery(String q) {
        String goal = UssdVoiceHandler.goalFor(q);
        if (goal == null) return;
        for (int i = 0; i < providers.size(); i++) {
            String n = providers.get(i).displayName().toLowerCase(Locale.ROOT);
            if ((q.contains("airtel") && n.contains("airtel")) || (q.contains("mtn") && n.contains("mtn"))
                    || (q.contains("zamtel") && n.contains("zamtel"))) {
                providerIndex = i;
                reloadServices();
            }
        }
        if (service == null) {
            showPlan("No service is set up for this network yet. Add it, then Discover menus.", null);
            return;
        }
        final String details = UssdVoiceHandler.describeDetails(q);
        showPlan("Checking the live menu for \"" + goal + "\"...", null);
        setBadge("LEARNING");
        navigation.prepare(service, subId(), goal, new UssdNavigationEngine.Result() {
            @Override
            public void onPlan(UssdNavigationPlanner.Plan plan, boolean verified, String message, String dialCode) {
                StringBuilder sb = new StringBuilder();
                for (UssdNavigationPlanner.Step s : plan.steps) sb.append(s.number).append(". ").append(s.label).append("  >  ");
                String path = sb.substring(0, sb.length() - 5);
                String text = service.name + ": " + path + "\nCode: " + dialCode + "\n" + message
                        + (details.isEmpty() ? "" : "\nDetails I heard (check them on screen): " + details)
                        + "\n\nI'll open the dialer. Read every screen, check the recipient and amount, and enter your PIN yourself. "
                        + "I can't confirm the result for you.";
                setBadge(verified ? "VERIFIED" : "UNVERIFIED");
                showPlan(text, dialCode);
            }

            @Override
            public void onNoPlan(String message) {
                setBadge("SESSION FAILED");
                showPlan(message, null);
                renderStored();
            }
        });
    }

    private void showPlan(String text, String dialCode) {
        planPanel.setVisibility(View.VISIBLE);
        planText.setText(text);
        pendingDialCode = dialCode;
        findViewById(R.id.ussdDial).setVisibility(dialCode == null ? View.GONE : View.VISIBLE);
    }

    private void openDialer() {
        if (pendingDialCode == null) return;
        if (service != null) db.logNav(service.id, "", "DIALER_OPENED", pendingDialCode);
        startActivity(UssdNavigationEngine.dialIntent(pendingDialCode));
        renderStored();
    }

    // ------------------------------------------------------------ rendering

    private void setBadge(String text) {
        badge.setText(text);
        int color;
        switch (text) {
            case "LEARNING": color = R.color.accent_light; break;
            case "MENU DISCOVERED": color = R.color.cyan; break;
            case "MENU UPDATED": color = R.color.warning; break;
            case "VERIFIED": color = R.color.success; break;
            case "SESSION FAILED": color = R.color.error; break;
            default: color = R.color.text_secondary;
        }
        badge.setTextColor(ContextCompat.getColor(this, color));
    }

    private void render() {
        renderStored();
    }

    private void renderStored() {
        history.setText(joinLines(db.recentHistory(12), "Nothing yet."));
        if (service == null) {
            tree.setText("No service selected.");
            last.setText("");
            return;
        }
        long when = db.lastDiscovery(service.id);
        last.setText(when == 0 ? "Not discovered yet." : "Last discovery: "
                + new SimpleDateFormat("d MMM yyyy HH:mm", Locale.getDefault()).format(new Date(when)));
        List<UssdNodeSnapshot> nodes = db.loadNodes(service.id);
        if (nodes.isEmpty()) {
            tree.setText("Nothing learned for " + service.name + " yet.");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (UssdNodeSnapshot n : nodes) {
            int depth = n.path.isEmpty() ? 0 : n.path.split("/").length;
            String indent = "      ".substring(0, Math.min(depth, 3) * 2);
            String status = n.status == UssdDatabase.VERIFIED ? "VERIFIED" : n.status == UssdDatabase.CHANGED ? "CHANGED" : "UNVERIFIED";
            if (n.kind == UssdMenu.Kind.MANUAL) {
                sb.append(indent).append(n.path).append("  ").append(n.title).append("  [manual: left to you]\n");
                continue;
            }
            sb.append(indent).append(n.path.isEmpty() ? "Main menu" : n.path).append("  ")
                    .append(n.title).append("  [").append(n.kind == UssdMenu.Kind.MENU ? status : n.kind.name()).append("]\n");
            for (UssdOption o : n.options) {
                sb.append(indent).append("   ").append(o.number).append(". ").append(o.label)
                        .append(o.sensitive ? "  (sensitive)" : "").append('\n');
            }
        }
        tree.setText(sb.toString());
    }

    private static String joinLines(List<String> lines, String empty) {
        if (lines.isEmpty()) return empty;
        return String.join("\n", lines);
    }
}
