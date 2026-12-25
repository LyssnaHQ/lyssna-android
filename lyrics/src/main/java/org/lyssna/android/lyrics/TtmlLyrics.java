package org.lyssna.android.lyrics;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

/** Reads the timed text returned by the Lyssna catalogue. */
public final class TtmlLyrics {
    private static final String METADATA = "http://www.w3.org/ns/ttml#metadata";
    private static final String LRC_RED = "http://lrc.red/lyric-ttml-internal";
    private static final Pattern CLOCK = Pattern.compile("(?:(\\d+):)?(\\d+):(\\d+(?:\\.\\d+)?)");
    private static final Pattern ELAPSED = Pattern.compile("(\\d+(?:\\.\\d+)?)(ms|s)");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private TtmlLyrics() {
    }

    /** Whether an lrc.red sync is one lrc.red does not mark as timed by a model. */
    static boolean timedByPerson(String xml) {
        try {
            return !"true".equals(root(xml).getAttributeNS(LRC_RED, "byModel"));
        } catch (IOException error) {
            return false;
        }
    }

    private static Element root(String xml) throws IOException {
        if (xml.contains("<!DOCTYPE")) throw new IOException("TTML document types are unsupported");
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setExpandEntityReferences(false);
            Element root = factory.newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)))
                .getDocumentElement();
            if (!"tt".equals(root.getLocalName())) throw new IOException("Invalid TTML root");
            return root;
        } catch (ParserConfigurationException | SAXException error) {
            throw new IOException("Invalid TTML", error);
        }
    }

    public static Lyrics parse(String xml, long offsetMs) throws IOException {
        Element root = root(xml);
        NodeList bodies = root.getElementsByTagNameNS("*", "body");
        List<Lyrics.Line> lines = new ArrayList<>();
        for (int body = 0; body < bodies.getLength(); body++) {
            NodeList paragraphs = ((Element) bodies.item(body)).getElementsByTagNameNS("*", "p");
            for (int index = 0; index < paragraphs.getLength(); index++) {
                Element paragraph = (Element) paragraphs.item(index);
                if (isAnnotation(paragraph)) continue;
                LineText line = new LineText();
                for (Node child = paragraph.getFirstChild(); child != null; child = child.getNextSibling()) {
                    line.collect(child, offsetMs, 0);
                }
                String text = line.text.toString().trim();
                if (!text.isEmpty()) {
                    long start = shifted(time(paragraph.getAttribute("begin")), offsetMs);
                    if (start < 0) {
                        for (Lyrics.Word word : line.words) {
                            start = start < 0 ? word.startMs() : Math.min(start, word.startMs());
                        }
                    }
                    lines.add(new Lyrics.Line(text, start, line.words));
                }
            }
        }
        return new Lyrics(lines, false);
    }

    private static boolean isAnnotation(Element element) {
        String role = element.getAttributeNS(METADATA, "role");
        return role.equals("x-bg") || role.contains("translation")
            || role.contains("roman") || role.contains("transliteration");
    }

    private static long time(String value) {
        Matcher clock = CLOCK.matcher(value);
        if (clock.matches()) {
            double hours = clock.group(1) == null ? 0 : Double.parseDouble(clock.group(1));
            double minutes = Double.parseDouble(clock.group(2));
            double seconds = Double.parseDouble(clock.group(3));
            return Math.round((hours * 3600 + minutes * 60 + seconds) * 1000);
        }
        Matcher elapsed = ELAPSED.matcher(value);
        if (!elapsed.matches()) return -1;
        double units = elapsed.group(2).equals("ms") ? 1 : 1000;
        return Math.round(Double.parseDouble(elapsed.group(1)) * units);
    }

    private static long shifted(long time, long offset) {
        if (time < 0) return -1;
        if (offset > Long.MAX_VALUE - time) return Long.MAX_VALUE;
        return Math.max(0, time + offset);
    }

    private static final class LineText {
        private final StringBuilder text = new StringBuilder();
        private final List<Lyrics.Word> words = new ArrayList<>();

        void collect(Node node, long offset, int depth) throws IOException {
            if (depth >= 64) throw new IOException("TTML nesting is too deep");
            if (!(node instanceof Element element)) {
                if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                    append(WHITESPACE.matcher(node.getNodeValue()).replaceAll(" "));
                }
                return;
            }
            if (isAnnotation(element)) return;
            if ("br".equals(element.getLocalName())) {
                append(" ");
                return;
            }
            int start = text.length();
            int previousWords = words.size();
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                collect(child, offset, depth + 1);
            }
            long startMs = shifted(time(element.getAttribute("begin")), offset);
            if (startMs < 0 || words.size() != previousWords) return;
            int end = text.length();
            while (start < end && text.charAt(start) == ' ') start++;
            while (end > start && text.charAt(end - 1) == ' ') end--;
            if (start < end) words.add(new Lyrics.Word(start, end, startMs));
        }

        private void append(String value) {
            if (value.startsWith(" ") && (text.length() == 0 || text.charAt(text.length() - 1) == ' ')) {
                text.append(value, 1, value.length());
            } else {
                text.append(value);
            }
        }
    }
}
