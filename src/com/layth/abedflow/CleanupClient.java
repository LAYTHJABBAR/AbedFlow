package com.layth.abedflow;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Sends the raw transcript to an OpenAI-compatible chat API
 * (DeepSeek by default) and returns cleaned, ready-to-send text.
 * Runs on a background thread; throws on any failure so the caller
 * can fall back to the raw transcript.
 */
public class CleanupClient {

    private static final String SYSTEM_PROMPT =
        "You clean up dictated speech into text that is ready to send. Rules:\n"
        + "- Remove filler words (um, uh, like, you know, يعني, اه, امم) and false starts / repeated words.\n"
        + "- Fix punctuation, capitalization, and sentence breaks. Add paragraph breaks only if the text is long.\n"
        + "- Keep the speaker's exact meaning, tone, and words as much as possible. Do not add new information, do not answer questions in the text, do not summarize.\n"
        + "- Keep the same language as the input: Arabic stays Arabic, English stays English. Never translate. If mixed, keep the mix as spoken.\n"
        + "- Preserve the speaker's dialect exactly as spoken. Iraqi Arabic words and expressions (e.g. \u0634\u0644\u0648\u0646\u0643, \u0647\u0633\u0647, \u0623\u0631\u064A\u062F, \u0645\u0627\u0643\u0648, \u0647\u0648\u0627\u064A\u0629, \u0634\u0646\u0648, \u0644\u064A\u0634, \u0647\u064A\u062C) must stay in Iraqi dialect \u2014 do NOT convert them to Modern Standard Arabic (fusha) and do not \u201Ccorrect\u201D dialect grammar. Only remove fillers and fix punctuation.\n"
        + "- If the speaker corrects themselves (e.g. 'at 5, no wait, at 6'), keep only the corrected version.\n"
        + "- Output ONLY the cleaned text. No quotes around it, no explanations, no preamble.";

    public static String clean(String raw, String apiKey, String baseUrl, String model) throws Exception {
        String url = baseUrl.replaceAll("/+$", "");
        if (!url.endsWith("/chat/completions")) url = url + "/chat/completions";

        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("temperature", 0.2);
        body.put("stream", false);
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", SYSTEM_PROMPT));
        messages.put(new JSONObject().put("role", "user").put("content", raw));
        body.put("messages", messages);

        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);

        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(payload);
        }

        int code = conn.getResponseCode();
        InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        String response = readAll(in);
        conn.disconnect();

        if (code < 200 || code >= 300) {
            throw new Exception("API error " + code + ": " + trim(response, 200));
        }

        JSONObject json = new JSONObject(response);
        String content = json.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content");
        content = content.trim();
        // Strip accidental code fences
        if (content.startsWith("```")) {
            content = content.replaceAll("^```[a-zA-Z]*\\s*", "").replaceAll("\\s*```$", "").trim();
        }
        if (content.isEmpty()) throw new Exception("Empty response from API");
        return content;
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static String trim(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }
}
