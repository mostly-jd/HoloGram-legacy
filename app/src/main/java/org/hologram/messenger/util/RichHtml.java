package org.hologram.messenger.util;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Imports a bounded HTML fragment as Telegram's native rich-message blocks. */
public final class RichHtml {
    public static final int MAX_SOURCE = 64 * 1024;
    private static final Pattern TAG = Pattern.compile("<!--.*?(?:-->|$)|<![^<>]*>|<(/?)([a-zA-Z][a-zA-Z0-9-]*)((?:[^<>\"']++|\"[^\"]*\"|'[^']*')*+)>", Pattern.DOTALL);
    private static final Pattern ATTR = Pattern.compile("([a-zA-Z_:][-a-zA-Z_:.0-9]*)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+)))?");
    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9a-fA-F]{1,6}|#X[0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,16});");
    private static final Pattern SPACE = Pattern.compile("[\\t\\n\\r\\f ]+");
    private static final String VOID = "|br|hr|img|input|meta|link|source|wbr|col|area|embed|param|";
    private static final String OMIT = "|head|script|style|iframe|object|template|";
    private static final String BLOCK = "|p|div|article|section|header|footer|main|h1|h2|h3|h4|h5|h6|pre|blockquote|ul|ol|details|hr|table|";

    private static final class Node {
        final String tag, text;
        final List<Node> children = new ArrayList<>();
        Map<String, String> attrs;

        Node(String tag, String text) { this.tag = tag; this.text = text; }
        String attr(String key) { return attrs == null || !attrs.containsKey(key) ? "" : attrs.get(key); }
        boolean has(String key) { return attrs != null && attrs.containsKey(key); }
        Node first(String name) {
            for (Node child : children) if (name.equals(child.tag)) return child;
            return null;
        }
    }

    private RichHtml() {}

    public static JSONObject inputMessage(String html) throws JSONException {
        if (html.length() > MAX_SOURCE) throw new IllegalArgumentException("HTML exceeds the import limit");
        Node root = structure(html);
        Node doc = root.first("html");
        Node body = doc == null ? root.first("body") : doc.first("body");
        if (body == null) body = doc == null ? root : doc;
        JSONArray blocks = blocks(body.children, "");
        if (blocks.length() == 0) throw new IllegalArgumentException("The post has no content");
        return type("inputMessageRichMessage").put("message", type("inputRichMessage")
                .put("source", type("richMessageSourceBlocks").put("blocks", blocks))
                .put("is_rtl", "rtl".equalsIgnoreCase(body.attr("dir")) || (doc != null && "rtl".equalsIgnoreCase(doc.attr("dir"))))
                .put("detect_automatic_blocks", true));
    }

    private static Node structure(String html) {
        List<Node> stack = new ArrayList<>();
        Node root = new Node("", null);
        stack.add(root);
        Matcher tags = TAG.matcher(html);
        int previous = 0, nodes = 0;
        while (tags.find()) {
            if (++nodes > 2048) throw new IllegalArgumentException("Too many HTML tags");
            Node parent = stack.get(stack.size() - 1);
            if (tags.start() > previous) parent.children.add(new Node(null, decode(html.substring(previous, tags.start()))));
            previous = tags.end();
            if (tags.group(2) == null) continue;
            String tag = tags.group(2).toLowerCase(Locale.US);
            if (!tags.group(1).isEmpty()) {
                for (int i = stack.size() - 1; i > 0; i--) if (tag.equals(stack.get(i).tag)) {
                    stack.subList(i, stack.size()).clear();
                    break;
                }
                continue;
            }
            // HTML allows these end tags to be omitted before their next sibling.
            if ((tag.equals(parent.tag) && contains("|li|p|tr|td|th|", tag))
                    || (contains("|td|th|", parent.tag) && contains("|td|th|", tag))
                    || ("p".equals(parent.tag) && contains(BLOCK, tag))) {
                stack.remove(stack.size() - 1);
                parent = stack.get(stack.size() - 1);
            }
            String attributes = tags.group(3);
            Node node = new Node(tag, null);
            if (contains(OMIT, tag)) {
                Matcher end = Pattern.compile("(?i)</" + tag + "\\s*>").matcher(html);
                if (!end.find(previous)) return root;
                previous = end.end();
                tags.region(previous, html.length());
                continue;
            }
            Matcher attrs = ATTR.matcher(attributes);
            while (attrs.find()) {
                String value = attrs.group(2) != null ? attrs.group(2) : attrs.group(3) != null ? attrs.group(3) : attrs.group(4);
                if (node.attrs == null) node.attrs = new HashMap<>();
                node.attrs.put(attrs.group(1).toLowerCase(Locale.US), value == null ? "" : decode(value));
            }
            parent.children.add(node);
            if (!contains(VOID, tag) && !attributes.trim().endsWith("/")) {
                if (stack.size() >= 24) throw new IllegalArgumentException("HTML is nested too deeply");
                stack.add(node);
            }
        }
        if (previous < html.length()) stack.get(stack.size() - 1).children.add(new Node(null, decode(html.substring(previous))));
        return root;
    }

    private static JSONArray blocks(List<Node> nodes, String skip) throws JSONException {
        JSONArray result = new JSONArray();
        List<Node> pending = new ArrayList<>();
        for (Node node : nodes) {
            String tag = node.tag;
            if (skip.equals(tag)) continue;
            if (!contains(BLOCK, tag)) { pending.add(node); continue; }
            paragraph(result, pending);
            pending.clear();
            if (node.has("id") && !node.attr("id").isEmpty()) result.put(type("inputPageBlockAnchor").put("name", node.attr("id")));
            if (tag.length() == 2 && tag.charAt(0) == 'h') {
                result.put(type("inputPageBlockSectionHeading").put("text", inline(node.children)).put("size", tag.charAt(1) - '0'));
            } else if ("hr".equals(tag)) {
                result.put(type("inputPageBlockDivider"));
            } else if ("pre".equals(tag)) {
                StringBuilder code = new StringBuilder();
                rawText(node, code);
                Node nested = node.first("code");
                String language = nested == null ? "" : nested.attr("class");
                result.put(type("inputPageBlockPreformatted").put("text", plain(code.toString()))
                        .put("language", language.startsWith("language-") ? language.substring(9).split("\\s", 2)[0] : ""));
            } else if ("blockquote".equals(tag)) {
                JSONArray quote = blocks(node.children, "");
                if (quote.length() > 0) result.put(type(node.has("expandable")
                        ? "inputPageBlockExpandableBlockQuote" : "inputPageBlockBlockQuote").put("blocks", quote));
            } else if ("details".equals(tag)) {
                Node title = node.first("summary");
                JSONArray content = blocks(node.children, "summary");
                if (content.length() > 0) result.put(type("inputPageBlockDetails").put("header", title == null ? plain("Details") : inline(title.children))
                        .put("is_open", node.has("open")).put("blocks", content));
            } else if ("ol".equals(tag) || "ul".equals(tag)) {
                boolean numbered = "ol".equals(tag);
                JSONArray items = new JSONArray();
                int index = integer(node.attr("start"), 1);
                for (Node li : node.children) if ("li".equals(li.tag)) {
                    JSONArray child = blocks(li.children, "");
                    if (child.length() > 0) {
                        index = integer(li.attr("value"), index);
                        items.put(type("inputPageBlockListItem").put("value", numbered ? index : 0)
                                .put("type", numbered ? "1" : "").put("blocks", child));
                        if (index < Integer.MAX_VALUE) index++;
                    }
                }
                if (items.length() > 0) result.put(type("inputPageBlockList").put("items", items));
            } else if ("table".equals(tag)) {
                JSONArray rows = new JSONArray();
                tableRows(node, rows);
                Node caption = node.first("caption");
                if (rows.length() > 0) result.put(type("inputPageBlockTable").put("cells", rows).put("is_bordered", true)
                        .put("caption", caption == null ? plain("") : inline(caption.children)));
            } else {
                JSONArray nested = blocks(node.children, "");
                for (int i = 0; i < nested.length(); i++) result.put(nested.get(i));
            }
        }
        paragraph(result, pending);
        return result;
    }

    private static void tableRows(Node node, JSONArray rows) throws JSONException {
        for (Node row : node.children) {
            if (contains("|thead|tbody|tfoot|", row.tag)) tableRows(row, rows);
            else if ("tr".equals(row.tag)) {
                JSONArray cells = new JSONArray();
                for (Node cell : row.children) if (contains("|th|td|", cell.tag)) {
                    String alignment = cell.attr("align");
                    cells.put(type("pageBlockTableCell").put("text", inline(cell.children)).put("is_header", "th".equals(cell.tag))
                            .put("colspan", span(cell.attr("colspan"))).put("rowspan", span(cell.attr("rowspan")))
                            .put("align", type("pageBlockHorizontalAlignment" + ("right".equalsIgnoreCase(alignment) ? "Right" : "center".equalsIgnoreCase(alignment) ? "Center" : "Left")))
                            .put("valign", type("pageBlockVerticalAlignmentTop")));
                }
                if (cells.length() > 0) rows.put(cells);
            }
        }
    }

    private static int span(String s) { return Math.max(1, Math.min(16, integer(s, 1))); }

    private static void paragraph(JSONArray blocks, List<Node> pending) throws JSONException {
        if (pending.isEmpty()) return;
        JSONObject text = inline(pending);
        if (!"richTextPlain".equals(text.optString("@type")) || !text.optString("text").trim().isEmpty()) {
            blocks.put(type("inputPageBlockParagraph").put("text", text));
        }
    }

    private static JSONObject inline(List<Node> nodes) throws JSONException {
        JSONArray entries = new JSONArray();
        for (Node node : nodes) {
            JSONObject text = inline(node);
            if (text != null) entries.put(text);
        }
        if (entries.length() == 0) return plain("");
        return entries.length() == 1 ? entries.getJSONObject(0) : type("richTexts").put("texts", entries);
    }

    private static JSONObject inline(Node node) throws JSONException {
        if (node.tag == null) return plain(SPACE.matcher(node.text).replaceAll(" "));
        if ("br".equals(node.tag)) return plain("\n");
        if ("img".equals(node.tag)) return node.attr("alt").isEmpty() ? null : plain(node.attr("alt"));
        JSONObject text = inline(node.children);
        String kind;
        switch (node.tag) {
            case "b": case "strong": kind = "Bold"; break;
            case "i": case "em": kind = "Italic"; break;
            case "u": case "ins": kind = "Underline"; break;
            case "s": case "strike": case "del": kind = "Strikethrough"; break;
            case "code": case "tt": case "kbd": kind = "Fixed"; break;
            case "sub": kind = "Subscript"; break;
            case "sup": kind = "Superscript"; break;
            case "mark": kind = "Marked"; break;
            case "tg-spoiler": kind = "Spoiler"; break;
            case "span": kind = node.attr("class").contains("tg-spoiler") ? "Spoiler" : null; break;
            case "tg-emoji":
                try {
                    StringBuilder alt = new StringBuilder();
                    rawText(node, alt);
                    long id = Long.parseLong(node.attr("emoji-id"));
                    if (id != 0 && alt.length() > 0) return type("richTextCustomEmoji").put("custom_emoji_id", Long.toString(id))
                            .put("alternative_text", alt.toString());
                } catch (NumberFormatException ignored) {}
                return text;
            case "a":
                String url = allowedUrl(node.attr("href"));
                if (url.startsWith("#")) return type("richTextAnchorLink").put("text", text).put("anchor_name", url.substring(1)).put("url", "");
                if (url.startsWith("mailto:")) return type("richTextEmailAddress").put("text", text).put("email_address", url.substring(7));
                if (url.startsWith("tel:")) return type("richTextPhoneNumber").put("text", text).put("phone_number", url.substring(4));
                return url.isEmpty() ? text : type("richTextUrl").put("text", text).put("url", url);
            default: kind = null;
        }
        return kind == null ? text : type("richText" + kind).put("text", text);
    }

    public static String allowedUrl(String raw) {
        String url = raw.trim();
        String lower = url.toLowerCase(Locale.US);
        for (int i = 0; i < url.length(); i++) if (Character.isISOControl(url.charAt(i))) return "";
        return lower.startsWith("https://") || lower.startsWith("http://") || lower.startsWith("tg://")
                || lower.startsWith("mailto:") || lower.startsWith("tel:") || lower.startsWith("#") ? url : "";
    }

    private static void rawText(Node node, StringBuilder out) {
        if (node.text != null) out.append(node.text);
        else if ("br".equals(node.tag)) out.append('\n');
        else for (Node child : node.children) rawText(child, out);
    }

    private static boolean contains(String values, String tag) { return tag != null && !tag.isEmpty() && values.contains("|" + tag + "|"); }
    private static JSONObject plain(String text) throws JSONException { return type("richTextPlain").put("text", text); }
    private static JSONObject type(String kind) throws JSONException { return new JSONObject().put("@type", kind); }
    private static int integer(String string, int fallback) {
        try { return Integer.parseInt(string); } catch (NumberFormatException e) { return fallback; }
    }

    private static String decode(String text) {
        Matcher match = ENTITY.matcher(text);
        StringBuilder out = null;
        int position = 0;
        while (match.find()) {
            if (out == null) out = new StringBuilder(text.length());
            out.append(text, position, match.start());
            position = match.end();
            String entity = match.group(1);
            int cp;
            switch (entity) {
                case "amp": cp = '&'; break;
                case "lt": cp = '<'; break;
                case "gt": cp = '>'; break;
                case "quot": cp = '"'; break;
                case "apos": cp = '\''; break;
                case "nbsp": cp = 160; break;
                case "copy": cp = 169; break;
                case "reg": cp = 174; break;
                case "mdash": cp = 8212; break;
                case "ndash": cp = 8211; break;
                case "hellip": cp = 8230; break;
                default:
                    if (!entity.startsWith("#")) cp = -1;
                    else if (entity.startsWith("#x") || entity.startsWith("#X")) cp = Integer.parseInt(entity.substring(2), 16);
                    else cp = Integer.parseInt(entity.substring(1));
            }
            if (cp == -1) out.append(match.group());
            else out.appendCodePoint(cp > 0 && Character.isValidCodePoint(cp) && (cp < 0xd800 || cp > 0xdfff) ? cp : 0xfffd);
        }
        return out == null ? text : out.append(text, position, text.length()).toString();
    }
}
