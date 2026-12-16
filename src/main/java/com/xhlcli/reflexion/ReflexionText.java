package com.xhlcli.reflexion;

import com.xhlcli.config.SecretRedactor;
import com.xhlcli.trace.TraceStore;
import java.util.*;
import java.util.regex.Pattern;

/** 先完整脱敏再截断，避免截断破坏私钥或结构化凭据的边界。 */
final class ReflexionText {
    private static final Pattern TERMS = Pattern.compile("[a-z0-9_]+(?:[./:-][a-z0-9_]+)*|\\p{IsHan}+");
    private static final Pattern CHINESE_STOP = Pattern.compile("为什么|如何|什么|怎么|为何|怎样|请问|帮我|一下|看看|这个|那个|刚才|当初|之前|现在|我们|是否|能否|没有|没用|使用|采用|方案|项目|请");
    private static final Set<String> STOP = Set.of("the", "a", "an", "is", "are", "was", "were", "why", "how", "what", "we", "i", "it", "this", "that", "please", "use", "using", "not", "do", "did", "does", "to", "for", "of", "and", "in");
    private ReflexionText() {}
    static String safe(String text, int maxChars) {
        String input = text == null ? "" : text;
        input = input.replaceAll("(?s)-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(?:-----END [A-Z ]*PRIVATE KEY-----|$)", "[已脱敏私钥]")
                .replaceAll("\\bsk-[A-Za-z0-9_-]{16,}", "[已脱敏密钥]");
        String safe = TraceStore.redactStructured(input, s -> SecretRedactor.redact(s, null));
        return safe.substring(0, Math.min(maxChars, safe.length()));
    }
    static Set<String> terms(String text) {
        var terms = new TreeSet<String>();
        String normalized = CHINESE_STOP.matcher((text == null ? "" : text).toLowerCase(Locale.ROOT)).replaceAll(" ");
        var matcher = TERMS.matcher(normalized);
        while (matcher.find()) {
            String term = matcher.group();
            if (Character.UnicodeScript.of(term.codePointAt(0)) == Character.UnicodeScript.HAN) {
                for (int n : new int[]{2, 3}) for (int i = 0; i + n <= term.length(); i++) terms.add(term.substring(i, i + n));
            } else if (!STOP.contains(term)) terms.add(term);
        }
        return terms;
    }
    static double similarity(String a, String b) {
        var left = terms(a); var right = terms(b);
        var union = new HashSet<>(left); union.addAll(right);
        left.retainAll(right);
        return union.isEmpty() ? 0 : left.size() / (double) union.size();
    }
}
