package com.layth.abedflow;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Foreground service that owns the floating bubble, speech recognition,
 * AI cleanup, and the floating preview card.
 */
public class BubbleService extends Service {

    public static final String ACTION_STOP = "com.layth.abedflow.STOP";
    private static volatile boolean running = false;
    public static boolean isRunning() { return running; }

    private static final int STATE_IDLE = 0;
    private static final int STATE_LISTENING = 1;
    private static final int STATE_PROCESSING = 2;

    private WindowManager wm;
    private Prefs prefs;
    private Handler mainHandler;
    private SpeechRecognizer recognizer;
    private ComponentName recognizerComponent; // service the current recognizer is bound to
    private static final long MAX_DICTATION_MS = 10 * 60 * 1000L; // 10-minute cap
    private static final int MAX_IMMEDIATE_FAILURES = 5;           // restart-loop guard
    private static final long SEGMENT_RESTART_DELAY_MS = 300;

    private int state = STATE_IDLE;
    private boolean sessionActive = false;  // a recognition segment is running
    private boolean dictating = false;      // continuous mode until user taps stop
    private boolean finishing = false;      // user tapped bubble to finish
    private boolean retried = false;        // transient-error retry used since last speech
    private StringBuilder accumulated = new StringBuilder(); // finalized segments
    private String segmentPartial = "";     // latest partial of the current segment
    private int generation = 0;             // ignores late callbacks from dead segments
    private int dictationId = 0;            // ignores timers from a previous dictation
    private int consecutiveImmediateFailures = 0;
    private long dictationStartMs = 0;
    private long segmentStartMs = 0;
    private String pendingNote = null;      // note to show on the preview card
    private String statusOverride = null;   // temporary status (e.g. "retrying…")
    private String languageOverride = null; // per-session fallback (ar-IQ -> ar-SA)
    private boolean languageFallbackNoted = false;
    private long statusOverrideUntilMs = 0;
    private Runnable finishWatchdog;
    private Runnable restartRunnable;
    private Runnable elapsedTicker;

    private TextView bubble;
    private WindowManager.LayoutParams bubbleParams;

    private LinearLayout statusCard;
    private TextView statusText;
    private WindowManager.LayoutParams statusParams;

    private LinearLayout previewCard;
    private WindowManager.LayoutParams previewParams;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        prefs = new Prefs(this);
        mainHandler = new Handler(Looper.getMainLooper());
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        startForegroundWithNotification();
        showBubble();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        generation++; // invalidate any pending callbacks/retries
        if (mainHandler != null) mainHandler.removeCallbacksAndMessages(null);
        destroyRecognizer();
        removeView(bubble);
        removeView(statusCard);
        removeView(previewCard);
        bubble = null; statusCard = null; previewCard = null;
        super.onDestroy();
    }

    // ---------- notification ----------

    private void startForegroundWithNotification() {
        String channelId = "abedflow";
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    channelId, "Abed Flow bubble", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, openApp,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, BubbleService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(this, channelId)
                .setContentTitle("Abed Flow is on")
                .setContentText("Tap the floating bubble and talk. Tap again to finish.")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(openPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop bubble", stopPi)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(1, n);
        }
    }

    // ---------- bubble ----------

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable circleBg(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setStroke(dp(2), Color.argb(90, 255, 255, 255));
        return d;
    }

    private GradientDrawable cardBg() {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(16));
        d.setColor(Color.rgb(30, 27, 46));
        d.setStroke(dp(1), Color.argb(70, 255, 255, 255));
        return d;
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void showBubble() {
        bubble = new TextView(this);
        bubble.setText("\uD83C\uDFA4"); // microphone
        bubble.setTextSize(24);
        bubble.setGravity(Gravity.CENTER);
        bubble.setBackground(circleBg(Color.rgb(124, 92, 255)));
        bubble.setElevation(dp(6));

        bubbleParams = new WindowManager.LayoutParams(
                dp(60), dp(60), overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = prefs.bubbleX();
        bubbleParams.y = prefs.bubbleY();

        bubble.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;
            private long downTime;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = bubbleParams.x;
                        startY = bubbleParams.y;
                        touchX = e.getRawX();
                        touchY = e.getRawY();
                        downTime = System.currentTimeMillis();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (e.getRawX() - touchX);
                        int dy = (int) (e.getRawY() - touchY);
                        if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) moved = true;
                        if (moved) {
                            bubbleParams.x = startX + dx;
                            bubbleParams.y = startY + dy;
                            wm.updateViewLayout(bubble, bubbleParams);
                            moveCardsWithBubble();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            prefs.setBubblePos(bubbleParams.x, bubbleParams.y);
                        } else if (System.currentTimeMillis() - downTime > 600) {
                            openMainActivity(); // long press = settings
                        } else {
                            onBubbleTap();
                        }
                        return true;
                }
                return false;
            }
        });

        wm.addView(bubble, bubbleParams);
    }

    private void setBubbleState(int s) {
        state = s;
        if (bubble == null) return;
        if (s == STATE_LISTENING) {
            bubble.setText("\u23F9"); // stop square
            bubble.setBackground(circleBg(Color.rgb(229, 57, 53)));
        } else if (s == STATE_PROCESSING) {
            bubble.setText("\u2026");
            bubble.setBackground(circleBg(Color.rgb(255, 167, 38)));
        } else {
            bubble.setText("\uD83C\uDFA4");
            bubble.setBackground(circleBg(Color.rgb(124, 92, 255)));
        }
    }

    private void openMainActivity() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    // ---------- dictation (continuous until tap-to-stop) ----------

    private void onBubbleTap() {
        if (state == STATE_IDLE) {
            startDictation();
        } else if (state == STATE_LISTENING && dictating && !finishing) {
            finishDictation(null);
        }
        // processing / already finishing: ignore taps
    }

    private void startDictation() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("No speech recognition service on this phone. Install/update the Google app.");
            return;
        }
        removePreview();
        dictating = true;
        finishing = false;
        retried = false;
        accumulated = new StringBuilder();
        segmentPartial = "";
        consecutiveImmediateFailures = 0;
        pendingNote = null;
        statusOverride = null;
        languageOverride = null;
        languageFallbackNoted = false;
        dictationStartMs = System.currentTimeMillis();
        final int id = ++dictationId;
        setBubbleState(STATE_LISTENING);
        updateStatus();
        startElapsedTicker(id);
        beginSegment(false);
    }

    /**
     * User tapped stop (or the 10-minute cap hit): finalize the current
     * segment, then run cleanup once on the full accumulated transcript.
     */
    private void finishDictation(String note) {
        if (!dictating || finishing) return;
        finishing = true;
        if (note != null) pendingNote = note;
        cancelRestart();
        stopElapsedTicker();
        statusOverride = null;
        showStatus("Finishing\u2026");
        if (recognizer != null && sessionActive) {
            // stopListening (not cancel): ask the service to finalize what
            // it heard in this segment and deliver onResults.
            try { recognizer.stopListening(); } catch (Exception ignored) { }
            armFinishWatchdog(generation, dictationId);
        } else {
            // Between segments (restart pending): nothing to wait for.
            finalizeDictation();
        }
    }

    /** Dictation is over: hand the full transcript to cleanup/output. */
    private void finalizeDictation() {
        cancelFinishWatchdog();
        cancelRestart();
        stopElapsedTicker();
        String full = fullTranscript();
        String note = pendingNote;
        dictating = false;
        finishing = false;
        pendingNote = null;
        segmentPartial = "";
        accumulated = new StringBuilder();
        if (full.isEmpty()) {
            setBubbleState(STATE_IDLE);
            hideStatus();
            toast(note != null ? note
                    : "Didn't catch that. Tap the bubble and try again.");
            return;
        }
        onTranscript(full, note);
    }

    /** Hard error: stop dictating, salvage what was heard, explain. */
    private void stopDictationWithError(int error) {
        String msg = friendlyError(error);
        appendSegment(segmentPartial);
        segmentPartial = "";
        if (accumulated.toString().trim().isEmpty()) {
            cancelFinishWatchdog();
            cancelRestart();
            stopElapsedTicker();
            dictating = false;
            finishing = false;
            setBubbleState(STATE_IDLE);
            hideStatus();
            toast(msg);
        } else {
            pendingNote = msg;
            toast(msg);
            finalizeDictation();
        }
    }

    /** If the service never answers after stopListening, salvage. */
    private void armFinishWatchdog(final int gen, final int id) {
        cancelFinishWatchdog();
        finishWatchdog = new Runnable() {
            @Override public void run() {
                if (gen != generation || id != dictationId
                        || !dictating || !finishing) return;
                sessionActive = false;
                if (recognizer != null) {
                    try { recognizer.cancel(); } catch (Exception ignored) { }
                }
                finalizeDictation(); // uses accumulated + segmentPartial
            }
        };
        mainHandler.postDelayed(finishWatchdog, 4000);
    }

    private void cancelFinishWatchdog() {
        if (finishWatchdog != null) {
            mainHandler.removeCallbacks(finishWatchdog);
            finishWatchdog = null;
        }
    }

    private void scheduleRestart(long delayMs, final boolean freshRecognizer) {
        cancelRestart();
        final int id = dictationId;
        restartRunnable = new Runnable() {
            @Override public void run() {
                if (id != dictationId || !dictating || finishing
                        || state != STATE_LISTENING) return;
                beginSegment(freshRecognizer);
            }
        };
        mainHandler.postDelayed(restartRunnable, delayMs);
    }

    private void cancelRestart() {
        if (restartRunnable != null) {
            mainHandler.removeCallbacks(restartRunnable);
            restartRunnable = null;
        }
    }

    /** 1-second ticker: elapsed time in the status card + 10-minute cap. */
    private void startElapsedTicker(final int id) {
        stopElapsedTicker();
        elapsedTicker = new Runnable() {
            @Override public void run() {
                if (id != dictationId || !dictating || finishing) return;
                if (System.currentTimeMillis() - dictationStartMs >= MAX_DICTATION_MS) {
                    toast("Dictation stopped at the 10-minute limit.");
                    finishDictation("Stopped at the 10-minute dictation limit.");
                    return;
                }
                updateStatus();
                mainHandler.postDelayed(this, 1000);
            }
        };
        mainHandler.postDelayed(elapsedTicker, 1000);
    }

    private void stopElapsedTicker() {
        if (elapsedTicker != null) {
            mainHandler.removeCallbacks(elapsedTicker);
            elapsedTicker = null;
        }
    }

    private String elapsedLabel() {
        long sec = (System.currentTimeMillis() - dictationStartMs) / 1000;
        return (sec / 60) + ":" + String.format(Locale.US, "%02d", sec % 60);
    }

    /** Live status card: header + accumulated text + current partial (tail). */
    private void updateStatus() {
        if (!dictating) return;
        if (statusOverride != null
                && System.currentTimeMillis() < statusOverrideUntilMs) {
            showStatus(statusOverride);
            return;
        }
        statusOverride = null;
        String text = fullTranscript();
        String header = "\uD83D\uDD34 Listening " + elapsedLabel()
                + " \u2014 tap bubble to finish";
        if (text.isEmpty()) {
            showStatus(header);
        } else {
            // Show the tail so a long dictation doesn't cover the screen.
            if (text.length() > 600) text = "\u2026" + text.substring(text.length() - 600);
            showStatus(header + "\n" + text);
        }
    }

    private void showStatusOverride(String msg, long durationMs) {
        statusOverride = msg;
        statusOverrideUntilMs = System.currentTimeMillis() + durationMs;
        showStatus(msg);
    }

    private void appendSegment(String text) {
        if (text == null) return;
        String t = text.trim();
        if (t.isEmpty()) return;
        if (accumulated.length() > 0
                && accumulated.charAt(accumulated.length() - 1) != ' ') {
            accumulated.append(' ');
        }
        accumulated.append(t);
    }

    private String fullTranscript() {
        String base = accumulated.toString().trim();
        String partial = segmentPartial == null ? "" : segmentPartial.trim();
        if (partial.isEmpty()) return base;
        return base.isEmpty() ? partial : base + " " + partial;
    }

    /**
     * Restart-loop guard: only failures that happen almost immediately
     * (service erroring the instant a segment starts, repeatedly) count.
     * A segment that listened through a long silence before timing out is
     * normal continuous dictation, not a loop.
     * Returns true if dictation should stop.
     */
    private boolean registerFailure() {
        if (System.currentTimeMillis() - segmentStartMs < 1500) {
            consecutiveImmediateFailures++;
        } else {
            consecutiveImmediateFailures = 0;
        }
        return consecutiveImmediateFailures >= MAX_IMMEDIATE_FAILURES;
    }

    private String recognitionLanguage() {
        if (languageOverride != null) return languageOverride;
        String lang = prefs.language();
        if ("ar-iq".equals(lang)) return "ar-IQ";
        if ("ar".equals(lang)) return "ar-SA";
        if ("en".equals(lang)) return "en-US";
        return Locale.getDefault().toLanguageTag();
    }

    /**
     * Start one recognition segment. Android's recognizer ends a segment
     * after a few seconds of silence; in continuous mode we append the
     * segment and immediately start the next one, so dictation only ends
     * when the user taps the bubble. The recognizer instance is reused
     * across segments (destroying/recreating per segment races the
     * service teardown and causes ERROR_SERVER_DISCONNECTED /
     * ERROR_RECOGNIZER_BUSY); only a transient-error retry forces a fresh
     * instance, bound to the next candidate service.
     */
    private void beginSegment(boolean freshRecognizer) {
        if (!dictating || finishing) return;
        segmentPartial = "";
        segmentStartMs = System.currentTimeMillis();
        final int gen = ++generation;

        if (freshRecognizer || recognizer == null) {
            destroyRecognizer();
            recognizer = createRecognizer(freshRecognizer);
            if (recognizer == null) {
                stopDictationWithError(SpeechRecognizer.ERROR_CLIENT);
                return;
            }
        } else if (sessionActive) {
            // Shouldn't happen, but never stack segments on one recognizer.
            try { recognizer.cancel(); } catch (Exception ignored) { }
        }

        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {
                if (gen == generation) updateStatus();
            }
            @Override public void onBeginningOfSpeech() {
                if (gen == generation) {
                    consecutiveImmediateFailures = 0;
                    retried = false; // speech flowing again: fresh retry budget
                }
            }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() {
                // Segment is wrapping up; onResults/onError will restart
                // the next segment unless the user tapped stop.
                if (gen == generation) updateStatus();
            }
            @Override public void onError(int error) {
                if (gen != generation) return;
                sessionActive = false;
                cancelFinishWatchdog();

                if (finishing) {
                    // User tapped stop: keep whatever was heard.
                    finalizeDictation();
                    return;
                }
                if (!dictating) return;

                // Silence timeout / no match: normal segment end while
                // the user pauses to think. Restart silently.
                if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT      // 6
                        || error == SpeechRecognizer.ERROR_NO_MATCH) {  // 7
                    boolean heard = !segmentPartial.trim().isEmpty();
                    appendSegment(segmentPartial);
                    segmentPartial = "";
                    if (heard) {
                        consecutiveImmediateFailures = 0;
                        retried = false;
                    } else if (registerFailure()) {
                        stopDictationWithError(error);
                        return;
                    }
                    updateStatus();
                    scheduleRestart(SEGMENT_RESTART_DELAY_MS, false);
                    return;
                }

                boolean transientError =
                        error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED   // 11
                        || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY    // 8
                        || error == SpeechRecognizer.ERROR_NETWORK;           // 2
                if (transientError) {
                    boolean heard = !segmentPartial.trim().isEmpty();
                    appendSegment(segmentPartial);
                    segmentPartial = "";
                    if (heard) consecutiveImmediateFailures = 0;
                    if (!retried) {
                        // One retry on a fresh recognizer bound to the next
                        // candidate service (e.g. Google -> default).
                        retried = true;
                        showStatusOverride(
                                error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                                        ? "Speech service disconnected, retrying\u2026"
                                        : "Dictation hiccup, retrying\u2026",
                                2000);
                        scheduleRestart(700, true);
                        return;
                    }
                    // Already retried since last speech: count it, keep
                    // trying briefly, then stop and salvage.
                    consecutiveImmediateFailures++;
                    if (consecutiveImmediateFailures >= MAX_IMMEDIATE_FAILURES) {
                        stopDictationWithError(error);
                        return;
                    }
                    scheduleRestart(1000, true);
                    return;
                }

                // Iraqi (ar-IQ) not supported/unavailable on this phone:
                // fall back to ar-SA for this session and keep dictating.
                if ((error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED   // 12
                        || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) // 13
                        && "ar-IQ".equals(recognitionLanguage())) {
                    languageOverride = "ar-SA";
                    appendSegment(segmentPartial);
                    segmentPartial = "";
                    if (!languageFallbackNoted) {
                        languageFallbackNoted = true;
                        showStatusOverride("ar-IQ unavailable, using ar-SA", 3000);
                    }
                    scheduleRestart(300, true);
                    return;
                }

                // Hard errors (permission, language, audio, server, …):
                // stop dictating, salvage accumulated text, explain.
                stopDictationWithError(error);
            }
            @Override public void onResults(Bundle results) {
                if (gen != generation) return;
                sessionActive = false;
                cancelFinishWatchdog();
                ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                String text = (list == null || list.isEmpty()) ? "" : list.get(0);
                if (text == null || text.trim().isEmpty()) text = segmentPartial;
                boolean heard = text != null && !text.trim().isEmpty();
                appendSegment(text);
                segmentPartial = "";
                if (heard) {
                    consecutiveImmediateFailures = 0;
                    retried = false;
                }
                if (finishing) {
                    finalizeDictation();
                    return;
                }
                if (!dictating) return;
                if (!heard && registerFailure()) {
                    stopDictationWithError(SpeechRecognizer.ERROR_NO_MATCH);
                    return;
                }
                updateStatus();
                scheduleRestart(SEGMENT_RESTART_DELAY_MS, false);
            }
            @Override public void onPartialResults(Bundle partial) {
                if (gen != generation) return;
                ArrayList<String> list = partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty() && !list.get(0).trim().isEmpty()) {
                    segmentPartial = list.get(0);
                    consecutiveImmediateFailures = 0;
                    retried = false;
                    statusOverride = null;
                    updateStatus();
                }
            }
            @Override public void onEvent(int eventType, Bundle params) { }
        });

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        String recLang = recognitionLanguage();
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, recLang);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, recLang);
        intent.putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        // Longer silence tolerance reduces segment churn (Google's
        // recognizer may ignore these; segment restart is the real
        // continuous mechanism).
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000);

        setBubbleState(STATE_LISTENING);
        updateStatus();
        try {
            sessionActive = true;
            recognizer.startListening(intent);
        } catch (Exception e) {
            sessionActive = false;
            if (!retried) {
                retried = true;
                showStatusOverride("Speech service disconnected, retrying\u2026", 2000);
                scheduleRestart(700, true);
            } else if (++consecutiveImmediateFailures >= MAX_IMMEDIATE_FAILURES) {
                stopDictationWithError(SpeechRecognizer.ERROR_CLIENT);
            } else {
                scheduleRestart(1000, true);
            }
        }
    }

    /**
     * Create a recognizer bound explicitly to Google's recognition service
     * when present. On Samsung phones the system default is often Samsung /
     * Bixby voice input, which disconnects third-party dictation with
     * ERROR_SERVER_DISCONNECTED (11); Google's service is reliable and has
     * the best Arabic support. (On-device recognition was considered but
     * not used: its Arabic language-pack availability varies by phone.)
     * On retry, fall through to the next candidate, ending with the
     * system default.
     */
    private SpeechRecognizer createRecognizer(boolean fallback) {
        List<ComponentName> candidates = recognitionCandidates();
        int index = fallback ? 1 : 0;
        while (index < candidates.size()) {
            ComponentName comp = candidates.get(index);
            try {
                SpeechRecognizer r = SpeechRecognizer.createSpeechRecognizer(this, comp);
                if (r != null) {
                    recognizerComponent = comp;
                    return r;
                }
            } catch (Exception ignored) {
                // try next candidate
            }
            index++;
        }
        try {
            recognizerComponent = null; // system default service
            return SpeechRecognizer.createSpeechRecognizer(this);
        } catch (Exception e) {
            return null;
        }
    }

    /** Recognition services on this phone, best first, Samsung/Bixby last. */
    private List<ComponentName> recognitionCandidates() {
        String[] preferredPackages = {
                "com.google.android.googlequicksearchbox", // Google app
                "com.google.android.tts",                  // Speech Services by Google
                "com.google.android.as",                   // Android System Intelligence
        };
        List<ComponentName> ordered = new ArrayList<ComponentName>();
        List<ComponentName> others = new ArrayList<ComponentName>();
        List<ComponentName> samsung = new ArrayList<ComponentName>();
        try {
            Intent query = new Intent(RecognitionService.SERVICE_INTERFACE);
            List<ResolveInfo> services =
                    getPackageManager().queryIntentServices(query, 0);
            if (services != null) {
                for (ResolveInfo info : services) {
                    if (info.serviceInfo == null) continue;
                    ComponentName comp = new ComponentName(
                            info.serviceInfo.packageName, info.serviceInfo.name);
                    String pkg = info.serviceInfo.packageName;
                    boolean preferred = false;
                    for (String p : preferredPackages) {
                        if (p.equals(pkg)) { preferred = true; break; }
                    }
                    if (preferred) {
                        // insert keeping preferredPackages order
                        int pos = ordered.size();
                        for (int i = 0; i < ordered.size(); i++) {
                            int existingRank = rank(preferredPackages, ordered.get(i).getPackageName());
                            int newRank = rank(preferredPackages, pkg);
                            if (newRank < existingRank) { pos = i; break; }
                        }
                        ordered.add(pos, comp);
                    } else if (pkg.startsWith("com.samsung") || pkg.contains("bixby")) {
                        samsung.add(comp);
                    } else {
                        others.add(comp);
                    }
                }
            }
        } catch (Exception ignored) {
            // fall through to system default
        }
        // Explicit well-known Google component, in case package visibility
        // hid it from the query above.
        ComponentName google = new ComponentName(
                "com.google.android.googlequicksearchbox",
                "com.google.android.voicesearch.serviceapi.GoogleRecognitionService");
        if (!ordered.contains(google)) {
            try {
                getPackageManager().getServiceInfo(google, 0);
                ordered.add(0, google);
            } catch (Exception ignored) {
                // not installed / not visible
            }
        }
        ordered.addAll(others);
        ordered.addAll(samsung);
        return ordered;
    }

    private int rank(String[] packages, String pkg) {
        for (int i = 0; i < packages.length; i++) {
            if (packages[i].equals(pkg)) return i;
        }
        return packages.length;
    }

    private String friendlyError(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:      // 1
            case SpeechRecognizer.ERROR_NETWORK:              // 2
                return "Speech service needs internet right now (offline pack not downloaded). Check your connection and try again.";
            case SpeechRecognizer.ERROR_AUDIO:                // 3
                return "Microphone problem. Check nothing else is using the mic, then try again.";
            case SpeechRecognizer.ERROR_SERVER:               // 4
                return "Speech service had a server problem. Tap the bubble to try again.";
            case SpeechRecognizer.ERROR_CLIENT:               // 5
                return "Dictation was interrupted. Tap the bubble to try again.";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:       // 6
            case SpeechRecognizer.ERROR_NO_MATCH:             // 7
                return "Didn't catch that. Tap the bubble and try again.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:      // 8
                return "Speech service is busy. Wait a second and tap the bubble again.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: // 9
                return "Microphone permission missing. Open Abed Flow to grant it.";
            case SpeechRecognizer.ERROR_TOO_MANY_REQUESTS:    // 10
                return "Too many dictation requests right now. Wait a bit and try again.";
            case SpeechRecognizer.ERROR_SERVER_DISCONNECTED:  // 11
                return "Speech service disconnected. Tap the bubble to try again.";
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:   // 12
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE:     // 13
                return "This language isn't available for dictation. Try the other language in Abed Flow settings, or download the language in Google voice typing settings.";
            default:
                return "Dictation didn't work this time. Tap the bubble to try again.";
        }
    }

    private void destroyRecognizer() {
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (Exception ignored) { }
            try { recognizer.destroy(); } catch (Exception ignored) { }
            recognizer = null;
            recognizerComponent = null;
            sessionActive = false;
        }
    }

    // ---------- cleanup + output ----------

    private void onTranscript(final String raw, final String note) {
        final String key = prefs.apiKey();
        if (key == null || key.isEmpty()) {
            finishWithText(raw, false, note);
            return;
        }
        setBubbleState(STATE_PROCESSING);
        showStatus("Cleaning up with AI\u2026");
        final String baseUrl = prefs.baseUrl();
        final String model = prefs.model();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String cleaned = CleanupClient.clean(raw, key, baseUrl, model);
                    mainHandler.post(new Runnable() {
                        @Override public void run() { finishWithText(cleaned, true, note); }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override public void run() {
                            String msg = "AI cleanup failed, using raw text. ("
                                    + shortMsg(e) + ")";
                            finishWithText(raw, false,
                                    note == null ? msg : note + " " + msg);
                        }
                    });
                }
            }
        }).start();
    }

    private String shortMsg(Exception e) {
        String m = e.getMessage();
        if (m == null) m = e.getClass().getSimpleName();
        return m.length() > 120 ? m.substring(0, 120) : m;
    }

    private void finishWithText(String text, boolean aiCleaned, String note) {
        setBubbleState(STATE_IDLE);
        hideStatus(); // overlay gone: front app's field is the insert target
        copyToClipboard(text); // clipboard backup either way

        // Auto-insert (default on): type straight into the focused field
        // of the front app, Wispr Flow style — no card tap needed.
        if (prefs.autoInsert() && InsertService.isRunning()) {
            if (InsertService.insertText(text)) {
                toastShort(note == null ? "Inserted \u2713"
                        : "Inserted \u2713 (" + note + ")");
                return;
            }
            // No focused field / insert refused: fall back to the card.
            String failNote = "Couldn't auto-insert \u2014 tap a text field, "
                    + "then Insert. Text is also copied.";
            note = (note == null) ? failNote : note + " " + failNote;
        }
        showPreview(text, aiCleaned, note);
    }

    private void copyToClipboard(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("Abed Flow", text));
    }

    // ---------- floating cards ----------

    private WindowManager.LayoutParams cardParams(int widthDp) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                dp(widthDp), WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        positionCard(p);
        return p;
    }

    private void positionCard(WindowManager.LayoutParams p) {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int x = bubbleParams.x;
        if (x + p.width > screenW - dp(8)) x = screenW - p.width - dp(8);
        if (x < dp(8)) x = dp(8);
        p.x = x;
        // Card above the bubble when there's room, otherwise below
        if (bubbleParams.y > dp(320)) {
            p.y = bubbleParams.y - dp(300);
        } else {
            p.y = bubbleParams.y + dp(70);
        }
    }

    private void moveCardsWithBubble() {
        if (statusCard != null && statusParams != null) {
            positionCard(statusParams);
            try { wm.updateViewLayout(statusCard, statusParams); } catch (Exception ignored) { }
        }
        if (previewCard != null && previewParams != null) {
            positionCard(previewParams);
            try { wm.updateViewLayout(previewCard, previewParams); } catch (Exception ignored) { }
        }
    }

    private void showStatus(String text) {
        if (statusCard == null) {
            statusCard = new LinearLayout(this);
            statusCard.setOrientation(LinearLayout.VERTICAL);
            statusCard.setBackground(cardBg());
            statusCard.setPadding(dp(14), dp(10), dp(14), dp(10));
            statusCard.setElevation(dp(6));
            statusText = new TextView(this);
            statusText.setTextColor(Color.WHITE);
            statusText.setTextSize(15);
            statusCard.addView(statusText);
            statusParams = cardParams(300);
            wm.addView(statusCard, statusParams);
        }
        statusText.setText(text);
        positionCard(statusParams);
        try { wm.updateViewLayout(statusCard, statusParams); } catch (Exception ignored) { }
    }

    private void hideStatus() {
        removeView(statusCard);
        statusCard = null;
        statusText = null;
        statusParams = null;
    }

    private Button cardButton(String label, int bgColor) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        b.setAllCaps(false);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(10));
        d.setColor(bgColor);
        b.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, dp(44), 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void showPreview(final String text, boolean aiCleaned, String note) {
        removePreview();
        previewCard = new LinearLayout(this);
        previewCard.setOrientation(LinearLayout.VERTICAL);
        previewCard.setBackground(cardBg());
        previewCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        previewCard.setElevation(dp(8));

        TextView title = new TextView(this);
        title.setText(aiCleaned ? "\u2728 Cleaned & copied \u2014 ready to paste"
                                : "Copied \u2014 ready to paste");
        title.setTextColor(Color.rgb(179, 157, 255));
        title.setTextSize(13);
        previewCard.addView(title);

        ScrollView scroll = new ScrollView(this);
        TextView body = new TextView(this);
        body.setText(text);
        body.setTextColor(Color.WHITE);
        body.setTextSize(16);
        body.setPadding(0, dp(6), 0, dp(6));
        scroll.addView(body);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(140));
        previewCard.addView(scroll, scrollLp);

        if (note != null) {
            TextView noteView = new TextView(this);
            noteView.setText(note);
            noteView.setTextColor(Color.rgb(255, 204, 128));
            noteView.setTextSize(12);
            previewCard.addView(noteView);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, 0);

        if (InsertService.isRunning()) {
            Button insert = cardButton("Insert", Color.rgb(124, 92, 255));
            insert.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (InsertService.insertText(text)) {
                        toastShort("Inserted \u2713");
                        removePreview();
                    } else {
                        toast("Tap a text field first, then Insert. Text is also copied.");
                    }
                }
            });
            row.addView(insert);
        }

        Button copy = cardButton("Copy", Color.rgb(69, 64, 96));
        copy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                copyToClipboard(text);
                toast("Copied");
            }
        });
        row.addView(copy);

        Button share = cardButton("Share", Color.rgb(69, 64, 96));
        share.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, text);
                Intent chooser = Intent.createChooser(send, "Share text");
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(chooser);
                removePreview();
            }
        });
        row.addView(share);

        Button close = cardButton("Close", Color.rgb(69, 64, 96));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { removePreview(); }
        });
        row.addView(close);

        previewCard.addView(row);

        if (!InsertService.isRunning() && !prefs.insertHintShown()) {
            // One-time hint: automatic typing needs the accessibility
            // insert service enabled.
            prefs.setInsertHintShown();
            TextView hint = new TextView(this);
            hint.setText("Enable direct insert in Abed Flow settings for automatic typing.");
            hint.setTextColor(Color.argb(170, 255, 255, 255));
            hint.setTextSize(11);
            hint.setPadding(0, dp(8), 0, 0);
            previewCard.addView(hint);
        }

        previewParams = cardParams(320);
        wm.addView(previewCard, previewParams);
    }

    private void removePreview() {
        removeView(previewCard);
        previewCard = null;
        previewParams = null;
    }

    private void removeView(View v) {
        if (v != null) {
            try { wm.removeView(v); } catch (Exception ignored) { }
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private void toastShort(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
