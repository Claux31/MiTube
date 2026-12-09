package com.liskovsoft.smartyoutubetv2.mobile;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.URLSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Conversor mínimo de Markdown a Spanned para las novedades de una release: títulos, viñetas, negrita y enlaces.
 * Lo demás queda como texto. Un texto plano (ofertas viejas ya cacheadas) sale igual.
 */
final class MarkdownLite {
    private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern INLINE = Pattern.compile("\\*\\*(.+?)\\*\\*|\\[([^\\]]+)\\]\\((\\S+?)\\)");

    private static final Pattern BULLET = Pattern.compile("^(?:[-*+]|\\d+[.)])\\s+");

    private MarkdownLite() {
    }

    static CharSequence toSpanned(String md) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        if (md == null) {
            return out;
        }
        String text = COMMENT.matcher(md.replace("\r", "")).replaceAll("");
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            int start = out.length();
            float size = 1f;
            if (line.startsWith("#")) {
                line = line.replaceFirst("^#+\\s*", "");
                size = line.isEmpty() ? 1f : 1.2f;
            } else if (BULLET.matcher(line).find()) {
                // "- ", "* ", "+ " o "1. ": todas salen como "• ", un punto por línea
                line = "• " + BULLET.matcher(line).replaceFirst("");
            }
            appendInline(out, line);
            if (size != 1f) {
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(size), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            out.append('\n');
        }
        // Sin saltos de línea sobrantes al final
        int end = out.length();
        while (end > 0 && out.charAt(end - 1) == '\n') {
            end--;
        }
        return out.delete(end, out.length());
    }

    /** Negrita y enlaces dentro de una línea. Solo https es tocable; otro esquema deja solo el texto. */
    private static void appendInline(SpannableStringBuilder out, String line) {
        Matcher m = INLINE.matcher(line);
        int last = 0;
        while (m.find()) {
            out.append(line, last, m.start());
            int s = out.length();
            if (m.group(1) != null) {
                out.append(m.group(1));
                out.setSpan(new StyleSpan(Typeface.BOLD), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                out.append(m.group(2));
                String url = m.group(3);
                if (url.regionMatches(true, 0, "https://", 0, 8)) {
                    out.setSpan(new URLSpan(url), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            last = m.end();
        }
        out.append(line, last, line.length());
    }
}
