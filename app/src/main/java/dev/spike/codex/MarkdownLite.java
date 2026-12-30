package dev.spike.codex;

import java.util.*;

/**
 * Zero-dependency linear-time Markdown block & inline parser for fast mobile streaming rendering.
 */
final class MarkdownLite {
    static final int TEXT = 0, HEADING = 1, CODE = 2, TABLE = 3, QUOTE = 4;

    static final class Block {
        final int type;
        final int level;
        final String lang;
        final String text;
        final List<String[]> rows;

        Block(int type, int level, String lang, String text, List<String[]> rows) {
            this.type = type;
            this.level = level;
            this.lang = lang;
            this.text = text;
            this.rows = rows;
        }
    }

    static List<Block> forFrame(String value, boolean streaming) {
        // Keep an unclosed fence, list or table as selectable plain text during deltas.
        // Parse the final snapshot once, including when the last delta has identical text.
        return streaming ? Collections.emptyList() : parseBlocks(value);
    }

    static List<Block> parseBlocks(String raw) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        String[] lines = raw.replace("\r\n", "\n").split("\n", -1);
        List<Block> blocks = new ArrayList<>();
        StringBuilder para = new StringBuilder();
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.trim();

            // Fenced code block
            if (trimmed.startsWith("```")) {
                flushPara(blocks, para);
                String lang = trimmed.substring(3).trim();
                if (lang.length() > 24) lang = lang.substring(0, 24);
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].trim().startsWith("```")) {
                    if (code.length() > 0) code.append('\n');
                    code.append(lines[i]);
                    i++;
                }
                if (i < lines.length) i++; // consume closing ```
                blocks.add(new Block(CODE, 0, lang, code.toString(), null));
                continue;
            }

            // Markdown table: header line with | followed by separator line like |---|---|
            if (trimmed.contains("|") && i + 1 < lines.length && isTableSep(lines[i + 1].trim())) {
                flushPara(blocks, para);
                List<String[]> rows = new ArrayList<>();
                rows.add(splitTableRow(trimmed));
                i += 2; // skip header + separator
                while (i < lines.length
                        && lines[i].trim().contains("|")
                        && !lines[i].trim().startsWith("```")) {
                    String rt = lines[i].trim();
                    if (rt.isEmpty()) break;
                    rows.add(splitTableRow(rt));
                    i++;
                }
                blocks.add(new Block(TABLE, 0, "", "", rows));
                continue;
            }

            // Heading (# / ## / ###)
            if (trimmed.startsWith("#")) {
                int lvl = 0;
                while (lvl < trimmed.length() && lvl < 4 && trimmed.charAt(lvl) == '#') lvl++;
                if (lvl >= 1 && lvl <= 4 && lvl < trimmed.length() && trimmed.charAt(lvl) == ' ') {
                    flushPara(blocks, para);
                    blocks.add(
                            new Block(HEADING, lvl, "", trimmed.substring(lvl + 1).trim(), null));
                    i++;
                    continue;
                }
            }

            // Blockquote
            if (trimmed.startsWith("> ") || trimmed.equals(">")) {
                flushPara(blocks, para);
                StringBuilder q = new StringBuilder();
                while (i < lines.length) {
                    String qt = lines[i].trim();
                    if (qt.startsWith("> ")) {
                        if (q.length() > 0) q.append('\n');
                        q.append(qt.substring(2));
                        i++;
                    } else if (qt.equals(">")) {
                        if (q.length() > 0) q.append('\n');
                        i++;
                    } else break;
                }
                blocks.add(new Block(QUOTE, 0, "", q.toString(), null));
                continue;
            }

            // Horizontal rule (skip visual noise)
            if (isHr(trimmed)) {
                flushPara(blocks, para);
                i++;
                continue;
            }

            if (trimmed.isEmpty()) {
                flushPara(blocks, para);
                i++;
                continue;
            }

            if (para.length() > 0) para.append('\n');
            if (trimmed.startsWith("- ") || trimmed.startsWith("* "))
                para.append("• ").append(trimmed.substring(2));
            else para.append(line);
            i++;
        }
        flushPara(blocks, para);
        return blocks;
    }

    private static void flushPara(List<Block> blocks, StringBuilder para) {
        if (para.length() > 0) {
            blocks.add(new Block(TEXT, 0, "", para.toString(), null));
            para.setLength(0);
        }
    }

    private static boolean isTableSep(String s) {
        if (s.isEmpty() || !s.contains("-")) return false;
        String core = s;
        if (core.startsWith("|")) core = core.substring(1);
        if (core.endsWith("|")) core = core.substring(0, core.length() - 1);
        String[] parts = core.split("\\|", -1);
        if (parts.length < 1) return false;
        for (String p : parts) {
            String pt = p.trim();
            if (!pt.matches(":?-{2,}:?")) return false;
        }
        return true;
    }

    static String[] splitTableRow(String s) {
        String core = s.trim();
        if (core.startsWith("|")) core = core.substring(1);
        if (core.endsWith("|")) core = core.substring(0, core.length() - 1);
        String[] parts = core.split("\\|", -1);
        for (int i = 0; i < parts.length; i++) parts[i] = parts[i].trim();
        return parts;
    }

    static final class Span {
        static final int BOLD = 1, CODE = 2, LINK = 3, IMAGE = 4;
        final int start, end, kind;
        final String target;

        Span(int start, int end, int kind) {
            this(start, end, kind, "");
        }

        Span(int start, int end, int kind, String target) {
            this.start = start;
            this.end = end;
            this.kind = kind;
            this.target = target == null ? "" : target;
        }
    }

    static final class InlineResult {
        final String plain;
        final List<Span> spans;

        InlineResult(String plain, List<Span> spans) {
            this.plain = plain;
            this.spans = spans;
        }
    }

    /** Parses inline `code` and **bold** in a single linear pass. */
    static InlineResult parseInline(String src) {
        if (src == null || src.isEmpty()) return new InlineResult("", Collections.emptyList());
        StringBuilder out = new StringBuilder(src.length());
        List<Span> spans = new ArrayList<>();
        int i = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '`') {
                int end = src.indexOf('`', i + 1);
                if (end > i + 1) {
                    int s = out.length();
                    out.append(src, i + 1, end);
                    spans.add(new Span(s, out.length(), Span.CODE));
                    i = end + 1;
                    continue;
                }
            } else if (c == '*' && i + 1 < n && src.charAt(i + 1) == '*') {
                int end = src.indexOf("**", i + 2);
                if (end > i + 2) {
                    int s = out.length();
                    out.append(src, i + 2, end);
                    spans.add(new Span(s, out.length(), Span.BOLD));
                    i = end + 2;
                    continue;
                }
            } else if ((c == '!' && i + 1 < n && src.charAt(i + 1) == '[') || c == '[') {
                boolean isImg = (c == '!');
                int lb = isImg ? i + 1 : i;
                int rb = src.indexOf(']', lb + 1);
                if (rb > lb && rb + 1 < n && src.charAt(rb + 1) == '(') {
                    int rp = src.indexOf(')', rb + 2);
                    if (rp > rb + 2) {
                        String label = src.substring(lb + 1, rb);
                        String target = src.substring(rb + 2, rp).trim();
                        if (!target.isEmpty()
                                && target.indexOf('\n') < 0
                                && label.indexOf('\n') < 0) {
                            if (target.startsWith("<")
                                    && target.endsWith(">")
                                    && target.length() > 2)
                                target = target.substring(1, target.length() - 1).trim();
                            int s = out.length();
                            String shown = label.trim().isEmpty() ? target : label.trim();
                            if (isImg) out.append("🖼 ").append(shown);
                            else out.append(shown);
                            spans.add(
                                    new Span(
                                            s,
                                            out.length(),
                                            isImg ? Span.IMAGE : Span.LINK,
                                            target));
                            i = rp + 1;
                            continue;
                        }
                    }
                }
            }
            out.append(c);
            i++;
        }
        return new InlineResult(out.toString(), spans);
    }

    static String localPath(String target) {
        if (target == null) return "";
        String t = target.trim();
        if (t.isEmpty()) return "";
        String low = t.toLowerCase(Locale.ROOT);
        if (low.startsWith("http://")
                || low.startsWith("https://")
                || low.startsWith("mailto:")
                || low.startsWith("javascript:")
                || low.startsWith("data:")) return "";
        if (low.startsWith("file://")) t = t.substring(7);
        int q = t.indexOf('?');
        if (q >= 0) t = t.substring(0, q);
        int h = t.indexOf('#');
        if (h >= 0) t = t.substring(0, h);
        while (t.startsWith("./")) t = t.substring(2);
        t = t.trim();
        if (t.indexOf('\\') >= 0 || t.indexOf('\0') >= 0) return "";
        for (String part : t.split("/")) if (part.equals("..")) return "";
        return t;
    }

    static boolean isRenderableMedia(String path) {
        String low = path == null ? "" : path.toLowerCase(Locale.ROOT);
        return low.endsWith(".svg")
                || low.endsWith(".html")
                || low.endsWith(".htm")
                || low.endsWith(".png")
                || low.endsWith(".jpg")
                || low.endsWith(".jpeg")
                || low.endsWith(".webp")
                || low.endsWith(".gif");
    }

    static String wrapSvgHtml(String svgContent) {
        return wrapSvgHtml(svgContent, ThemeTokens.DARK);
    }

    static String wrapSvgHtml(String svgContent, ThemeTokens tokens) {
        String s = svgContent == null ? "" : svgContent.trim();
        s = s.replaceFirst("(?is)^<\\?xml[^>]*\\?>\\s*", "");
        s = s.replaceFirst("(?is)^<!DOCTYPE[^>]*>\\s*", "");
        return "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\""
                   + " content=\"width=device-width,initial-scale=1.0,maximum-scale=5.0,user-scalable=yes\">"
                   + "<style>html,body{margin:0;padding:"
                + tokens.gap
                + "px;background:"
                + ThemeTokens.css(tokens.BG)
                + ";min-height:100%;box-sizing:border-box}"
                + ".stage{width:100%;background:"
                + ThemeTokens.css(tokens.artboard)
                + ";border-radius:"
                + tokens.radiusSmall
                + "px;overflow:hidden}.stage>svg{width:100%;max-width:100%;height:auto;display:block}</style></head><body><div"
                + " class=\"stage\">"
                + s
                + "</div></body></html>";
    }

    private MarkdownLite() {}

    private static boolean isHr(String s) {
        if (s.length() < 3) return false;
        char ch = 0;
        int cnt = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t') continue;
            if (c != '-' && c != '*' && c != '_') return false;
            if (ch == 0) ch = c;
            else if (c != ch) return false;
            cnt++;
        }
        return cnt >= 3;
    }
}
