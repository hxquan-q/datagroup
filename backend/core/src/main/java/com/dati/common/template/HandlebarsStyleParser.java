package com.dati.common.template;

import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Handlebars-style template parser. Scans for {{ }} delimiters and produces an AST.
 * Context-free: does NOT understand SQL syntax (quotes, comments).
 *
 * <pre>
 * Grammar (V1):
 *   template  := (text | var | ifBlock | whereBlock)*
 *   var       := '{{' name (':' default)? '}}' | '{{{' name (':' default)? '}}}'
 *   ifBlock   := '{{#if ' name '}}' template '{{/if}}'
 *   whereBlock:= '{{#where}}' template '{{/where}}'
 *   escape    := '\{{' → literal '{{' ; '\{{{' → literal '{{{'
 * </pre>
 */
@Component
public class HandlebarsStyleParser implements TemplateParser {

    private static final Pattern VAR_NAME = Pattern.compile("[\\p{L}\\p{N}_.]+");

    @Override
    public CompiledTemplate parse(String template) throws TemplateParseException {
        List<Node> nodes = new ArrayList<>();
        StringBuilder textBuf = new StringBuilder();
        int i = 0;
        int len = template.length();

        while (i < len) {
            // Escape: \{{{ → literal {{{
            if (template.charAt(i) == '\\' && i + 3 < len
                    && template.charAt(i + 1) == '{' && template.charAt(i + 2) == '{' && template.charAt(i + 3) == '{') {
                textBuf.append("{{{");
                i += 4;
                continue;
            }
            // Escape: \{{  → literal {{
            if (template.charAt(i) == '\\' && i + 2 < len
                    && template.charAt(i + 1) == '{' && template.charAt(i + 2) == '{') {
                textBuf.append("{{");
                i += 3;
                continue;
            }

            // Open tag: {{{
            if (template.charAt(i) == '{' && i + 2 < len && template.charAt(i + 1) == '{' && template.charAt(i + 2) == '{') {
                flushText(textBuf, nodes);
                i += 3; // past {{{

                int close = template.indexOf("}}}", i);
                if (close < 0) throw new TemplateParseException("Unclosed '{{{' at position " + (i - 3));

                String content = template.substring(i, close).trim();
                i = close + 3; // past }}}
                nodes.add(parseVar(content, true));
                continue;
            }

            // Open tag: {{
            if (template.charAt(i) == '{' && i + 1 < len && template.charAt(i + 1) == '{') {
                flushText(textBuf, nodes);
                i += 2; // past {{

                int close = template.indexOf("}}", i);
                if (close < 0) throw new TemplateParseException("Unclosed '{{' at position " + (i - 2));

                String content = template.substring(i, close).trim();
                i = close + 2; // past }}

                if (content.startsWith("#")) {
                    i = parseBlock(template, content, i, nodes);
                } else if (content.startsWith("/")) {
                    throw new TemplateParseException("Unexpected closing tag '{{" + content + "}}'");
                } else {
                    nodes.add(parseVar(content));
                }
                continue;
            }

            textBuf.append(template.charAt(i));
            i++;
        }

        flushText(textBuf, nodes);
        return new ParsedTemplate(nodes);
    }

    private int parseBlock(String template, String content, int pos, List<Node> nodes) {
        String directive = content.substring(1).trim(); // strip '#'

        if (directive.startsWith("if ")) {
            String cond = directive.substring(3).trim();
            validateVarName(cond, "condition");
            return parseGenericBlock(template, "if", pos,
                    IfNode::new, cond, nodes);
        }
        if (directive.equals("where")) {
            return parseGenericBlock(template, "where", pos,
                    (cnd, body) -> new WhereNode(body), null, nodes);
        }
        throw new TemplateParseException("Unknown block directive: '{{#" + directive + "}}'");
    }

    @FunctionalInterface
    private interface NodeFactory { Node create(String condition, List<Node> body); }

    private int parseGenericBlock(String template, String block, int pos,
                                   NodeFactory factory, String condition,
                                   List<Node> nodes) {
        ClosingTag tag = findMatchingEndTag(template, block, pos);
        String body = template.substring(pos, tag.start());
        // Block delimiters on their own lines do not contribute blank lines.
        int s = 0;
        while (s < body.length() && body.charAt(s) == '\n') s++;
        int e = body.length();
        while (e > s && body.charAt(e - 1) == '\n') e--;
        body = body.substring(s, e);
        ParsedTemplate sub = (ParsedTemplate) this.parse(body);
        nodes.add(factory.create(condition, sub.nodes()));
        return tag.end();
    }

    private VarNode parseVar(String content) {
        return parseVar(content, false);
    }

    private VarNode parseVar(String content, boolean raw) {
        int colon = content.indexOf(':');
        String name = (colon < 0) ? content : content.substring(0, colon);
        validateVarName(name, "variable");
        if (colon < 0) return new VarNode(name, null, raw);
        return new VarNode(name, content.substring(colon + 1), raw);
    }

    private static void validateVarName(String name, String label) {
        if (name.isEmpty() || !VAR_NAME.matcher(name).matches()) {
            throw new TemplateParseException(
                "Invalid " + label + " name: '" + name + "'. Use letters, numbers, underscores and dots only.");
        }
    }

    private record ClosingTag(int start, int end) {}

    private static ClosingTag findMatchingEndTag(String template, String block, int fromPos) {
        int depth = 1;
        int i = fromPos;
        while ((i = template.indexOf("{{", i)) >= 0) {
            int start = i;
            boolean raw = template.startsWith("{{{", i);
            i += raw ? 3 : 2;
            if (start > 0 && template.charAt(start - 1) == '\\') continue;
            int end = template.indexOf(raw ? "}}}" : "}}", i);
            if (end < 0) break;
            if (raw) {
                i = end + 3;
                continue;
            }
            String tag = template.substring(i, end).trim();
            i = end + 2;
            if (tag.startsWith("#")) {
                String nested = tag.substring(1).trim();
                if (nested.equals(block) || nested.startsWith(block + " ")) depth++;
            } else if (tag.startsWith("/") && tag.substring(1).trim().equals(block)) {
                if (--depth == 0) return new ClosingTag(start, i);
            }
        }
        throw new TemplateParseException("Unclosed block '" + block + "' at position " + fromPos
            + " — missing '{{/" + block + "}}'");
    }

    private void flushText(StringBuilder buf, List<Node> nodes) {
        if (!buf.isEmpty()) { nodes.add(new TextNode(buf.toString())); buf.setLength(0); }
    }
}
