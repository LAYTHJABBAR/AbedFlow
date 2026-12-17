package com.layth.abedflow;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Setup wizard + settings. All UI is built in code (no XML layouts),
 * same style as Abed Scores / AbedPrayer.
 */
public class MainActivity extends Activity {

    private static final int REQ_MIC = 1;
    private static final int REQ_NOTIF = 2;

    private Prefs prefs;
    private TextView overlayStatus, micStatus, insertStatus, bubbleStatus;
    private Button bubbleToggle;
    private EditText keyField, baseUrlField, modelField;
    private RadioGroup languageGroup;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatuses();
    }

    // ---------- UI helpers ----------

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(16));
        d.setColor(Color.rgb(30, 27, 46));
        c.setBackground(d);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(8));
        c.setLayoutParams(lp);
        return c;
    }

    private Button button(String label, int bg) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setAllCaps(false);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(12));
        d.setColor(bg);
        b.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        lp.setMargins(0, dp(8), 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private EditText field(String hint, String value, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(Color.argb(120, 255, 255, 255));
        e.setText(value);
        e.setTextColor(Color.WHITE);
        e.setTextSize(14);
        e.setSingleLine(true);
        if (password) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(10));
        d.setColor(Color.rgb(18, 16, 26));
        d.setStroke(dp(1), Color.argb(60, 255, 255, 255));
        e.setBackground(d);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        e.setLayoutParams(lp);
        return e;
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(24), dp(18), dp(32));
        scroll.addView(root);

        root.addView(text("\uD83C\uDFA4 Abed Flow", 28, Color.WHITE, true));
        root.addView(text("Talk in any app. A floating bubble listens, AI cleans your words, "
                + "and the text is typed straight into the app you're using \u2014 no typing, no filler words.",
                15, Color.argb(200, 255, 255, 255), false));

        // Step 1: permissions
        LinearLayout c1 = card();
        c1.addView(text("Step 1 \u2014 Permissions", 18, Color.WHITE, true));

        overlayStatus = text("", 14, Color.WHITE, false);
        c1.addView(overlayStatus);
        Button overlayBtn = button("Allow floating bubble (display over other apps)", Color.rgb(124, 92, 255));
        overlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        });
        c1.addView(overlayBtn);

        micStatus = text("", 14, Color.WHITE, false);
        micStatus.setPadding(0, dp(12), 0, 0);
        c1.addView(micStatus);
        Button micBtn = button("Allow microphone", Color.rgb(124, 92, 255));
        micBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            }
        });
        c1.addView(micBtn);

        insertStatus = text("", 14, Color.WHITE, false);
        insertStatus.setPadding(0, dp(12), 0, 0);
        c1.addView(insertStatus);
        c1.addView(text("Needed for automatic typing: lets Abed Flow put dictated text "
                + "straight into WhatsApp/Gmail/etc. Without it, text is copied and you paste manually.",
                12, Color.argb(160, 255, 255, 255), false));
        Button insertBtn = button("Enable direct insert (Accessibility)", Color.rgb(69, 64, 96));
        insertBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                toast("Installed apps \u2192 \"Abed Flow text insert\" \u2192 turn it on");
            }
        });
        c1.addView(insertBtn);
        c1.addView(text("Samsung tip: if the switch is greyed out, go to Settings \u2192 Apps "
                + "\u2192 Abed Flow \u2192 \u22EE (top corner) \u2192 Allow restricted settings, "
                + "then come back and enable it.",
                12, Color.argb(160, 255, 255, 255), false));

        Switch autoInsertSwitch = new Switch(this);
        autoInsertSwitch.setText("Auto-insert text");
        autoInsertSwitch.setTextColor(Color.WHITE);
        autoInsertSwitch.setTextSize(15);
        autoInsertSwitch.setChecked(prefs.autoInsert());
        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        switchLp.setMargins(0, dp(14), 0, 0);
        autoInsertSwitch.setLayoutParams(switchLp);
        autoInsertSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                prefs.setAutoInsert(checked);
                toast(checked
                        ? "Auto-insert on \u2014 text goes straight into the app"
                        : "Auto-insert off \u2014 preview card every time");
            }
        });
        c1.addView(autoInsertSwitch);
        c1.addView(text("When on (and direct insert above is enabled), finished dictation is "
                + "typed automatically into the text field you're using \u2014 no card, no paste. "
                + "If no field is focused, the preview card appears instead. "
                + "Text is always copied as a backup.",
                12, Color.argb(160, 255, 255, 255), false));
        root.addView(c1);

        // Step 2: API key
        LinearLayout c2 = card();
        c2.addView(text("Step 2 \u2014 AI cleanup key (DeepSeek)", 18, Color.WHITE, true));
        c2.addView(text("Get a key at platform.deepseek.com \u2192 API Keys. It is stored only on this phone. "
                + "Without a key, Abed Flow still works but gives you the raw transcript.",
                13, Color.argb(190, 255, 255, 255), false));
        keyField = field("DeepSeek API key (sk-...)", prefs.apiKey(), true);
        c2.addView(keyField);
        baseUrlField = field("API base URL", prefs.baseUrl(), false);
        c2.addView(baseUrlField);
        modelField = field("Model", prefs.model(), false);
        c2.addView(modelField);
        c2.addView(text("Advanced: point the base URL/model at any OpenAI-compatible API "
                + "(e.g. a free tier) if you prefer.",
                12, Color.argb(160, 255, 255, 255), false));
        Button saveBtn = button("Save settings", Color.rgb(124, 92, 255));
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveSettings(); }
        });
        c2.addView(saveBtn);
        root.addView(c2);

        // Step 3: language
        LinearLayout c3 = card();
        c3.addView(text("Step 3 \u2014 Dictation language", 18, Color.WHITE, true));
        languageGroup = new RadioGroup(this);
        RadioButton arIq = radio("Arabic \u2014 Iraqi dialect (\u0639\u0631\u0627\u0642\u064A) \u2B50", "ar-iq");
        RadioButton ar = radio("Arabic (ar-SA)", "ar");
        RadioButton en = radio("English (en-US)", "en");
        RadioButton auto = radio("Auto (phone language)", "auto");
        languageGroup.addView(arIq);
        languageGroup.addView(ar);
        languageGroup.addView(en);
        languageGroup.addView(auto);
        String lang = prefs.language();
        if ("ar".equals(lang)) ar.setChecked(true);
        else if ("en".equals(lang)) en.setChecked(true);
        else if ("auto".equals(lang)) auto.setChecked(true);
        else arIq.setChecked(true);
        languageGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup group, int checkedId) {
                View rb = group.findViewById(checkedId);
                if (rb != null && rb.getTag() != null) {
                    prefs.setLanguage(rb.getTag().toString());
                }
            }
        });
        c3.addView(languageGroup);
        c3.addView(text("Speaking Iraqi dialect? Pick \u201CArabic \u2014 Iraqi\u201D above. "
                + "For best results, add Arabic in Google voice typing settings "
                + "(Settings \u2192 General management \u2192 Keyboard list and default \u2192 "
                + "Google Voice Typing) and download the Arabic language pack if offered.",
                12, Color.argb(170, 255, 255, 255), false));
        root.addView(c3);

        // Step 4: start
        LinearLayout c4 = card();
        c4.addView(text("Step 4 \u2014 Start the bubble", 18, Color.WHITE, true));
        bubbleStatus = text("", 14, Color.WHITE, false);
        c4.addView(bubbleStatus);
        bubbleToggle = button("Start bubble", Color.rgb(0, 150, 90));
        bubbleToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleBubble(); }
        });
        c4.addView(bubbleToggle);
        c4.addView(text("How to use:\n"
                + "\u2022 Drag the bubble anywhere.\n"
                + "\u2022 Tap a text field first (e.g. WhatsApp message box), then tap the bubble.\n"
                + "\u2022 Talk as long as you like (pauses are fine), tap the bubble again to finish.\n"
                + "\u2022 With auto-insert on, cleaned text is typed straight into the field.\n"
                + "\u2022 Otherwise a card appears \u2014 tap Insert or paste. Text is always copied.\n"
                + "\u2022 Long-press the bubble to come back here.",
                13, Color.argb(200, 255, 255, 255), false));
        root.addView(c4);

        root.addView(text("Privacy: your voice is handled by Android's speech service. "
                + "Only the transcript text is sent to your AI provider, and only if you entered a key.",
                12, Color.argb(150, 255, 255, 255), false));

        return scroll;
    }

    private RadioButton radio(String label, String tag) {
        RadioButton r = new RadioButton(this);
        r.setText(label);
        r.setTextColor(Color.WHITE);
        r.setTextSize(15);
        r.setTag(tag);
        r.setId(View.generateViewId());
        return r;
    }

    // ---------- logic ----------

    private boolean hasOverlay() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    private boolean hasMic() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void refreshStatuses() {
        if (overlayStatus == null) return;
        overlayStatus.setText((hasOverlay() ? "\u2705" : "\u274C")
                + " Floating bubble permission");
        micStatus.setText((hasMic() ? "\u2705" : "\u274C") + " Microphone permission");
        insertStatus.setText((InsertService.isRunning() ? "\u2705" : "\u2B1C")
                + " Direct insert (needed for auto-insert)");
        boolean running = BubbleService.isRunning();
        bubbleStatus.setText(running
                ? "Bubble is ON \u2014 it floats above your other apps."
                : "Bubble is off.");
        bubbleToggle.setText(running ? "Stop bubble" : "Start bubble");
    }

    private void saveSettings() {
        prefs.setApiKey(keyField.getText().toString());
        prefs.setBaseUrl(baseUrlField.getText().toString());
        prefs.setModel(modelField.getText().toString());
        toast(prefs.apiKey().isEmpty()
                ? "Saved. No key \u2014 raw transcript mode."
                : "Saved. AI cleanup is on.");
    }

    private void toggleBubble() {
        saveSettings();
        if (BubbleService.isRunning()) {
            stopService(new Intent(this, BubbleService.class));
            toast("Bubble stopped");
            refreshStatuses();
            return;
        }
        if (!hasOverlay()) {
            toast("First allow \"display over other apps\" in Step 1");
            return;
        }
        if (!hasMic()) {
            toast("First allow the microphone in Step 1");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
        Intent i = new Intent(this, BubbleService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        toast("Bubble started \u2014 switch to any app and tap it");
        // Give the service a moment, then refresh the button label
        bubbleToggle.postDelayed(new Runnable() {
            @Override public void run() { refreshStatuses(); }
        }, 600);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshStatuses();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }
}
