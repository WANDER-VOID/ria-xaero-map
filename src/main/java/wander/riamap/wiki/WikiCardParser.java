package wander.riamap.wiki;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Extracts the RIA infobox ("卡片") plus the lead paragraph from MediaWiki parse output.
 * The wiki uses the standard {@code table.infobox} markup, so this is deliberately generic:
 * any infobox with label/value rows becomes a card.
 */
public final class WikiCardParser {

    public WikiCard parse(String html, String requestedTitle, String baseUrl) {
        Document document = Jsoup.parse(html == null ? "" : html, baseUrl + "/");
        Element infobox = document.selectFirst("table.infobox");
        String title = requestedTitle;
        String subtitle = "";
        String imageUrl = null;

        List<WikiCard.Section> sections = new ArrayList<>();
        String currentHeader = "";
        List<WikiCard.Row> currentRows = new ArrayList<>();

        if (infobox != null) {
            Element titleElement = infobox.selectFirst(".infobox-above .fn, .infobox-above, .infobox-title");
            if (titleElement != null && !titleElement.text().isBlank()) {
                title = titleElement.text().trim();
            }
            Element subtitleElement = infobox.selectFirst(".infobox-subheader");
            if (subtitleElement != null) {
                subtitle = subtitleElement.text().trim();
            }
            Element image = infobox.selectFirst("img");
            if (image != null) {
                imageUrl = bestImageUrl(image, baseUrl);
            }

            Element body = infobox.selectFirst("tbody");
            if (body == null) {
                body = infobox;
            }
            for (Element row : body.children()) {
                if (!row.tagName().equalsIgnoreCase("tr")) {
                    continue;
                }
                if (row.hasClass("infobox-navbar") || row.selectFirst(".infobox-navbar") != null) {
                    continue;
                }
                Element header = row.selectFirst("th.infobox-header");
                if (header != null) {
                    if (!currentRows.isEmpty()) {
                        sections.add(new WikiCard.Section(currentHeader, currentRows));
                        currentRows = new ArrayList<>();
                    }
                    currentHeader = clean(header.text());
                    continue;
                }
                Element label = row.selectFirst("th.infobox-label");
                Element value = row.selectFirst("td.infobox-data");
                if (label == null || value == null) {
                    value = row.selectFirst("td.infobox-full-data");
                    if (value == null) {
                        continue;
                    }
                }
                String labelText = label == null ? "" : clean(label.text());
                List<WikiCard.Segment> segments = segments(value, baseUrl);
                if (segments.isEmpty() && labelText.isBlank()) {
                    continue;
                }
                currentRows.add(new WikiCard.Row(labelText, segments));
            }
        }

        if (!currentRows.isEmpty()) {
            sections.add(new WikiCard.Section(currentHeader, currentRows));
        }

        // Fall back to the page heading when the infobox has no title.
        if (title == null || title.isBlank()) {
            Element h1 = document.selectFirst("h1");
            title = h1 == null ? requestedTitle : h1.text().trim();
        }

        List<WikiCard.Segment> leadSegments = new ArrayList<>();
        String lead = extractLead(document, baseUrl, leadSegments);

        String pageUrl = WikiClient.pageUrl(baseUrl, title);
        return new WikiCard(title, subtitle, title, pageUrl, sections, lead, leadSegments,
                imageUrl, infobox != null || !lead.isBlank(), "");
    }

    private static String extractLead(Document document, String baseUrl, List<WikiCard.Segment> segments) {
        Element content = document.selectFirst("div.mw-parser-output");
        if (content == null) {
            return "";
        }
        StringBuilder lead = new StringBuilder();
        int paragraphs = 0;
        for (Element child : content.children()) {
            if (!child.tagName().equalsIgnoreCase("p")) {
                continue;
            }
            if (child.parents().stream().anyMatch(parent -> parent.hasClass("infobox"))) {
                continue;
            }
            String text = clean(child.text());
            if (text.isEmpty()) {
                continue;
            }
            if (!lead.isEmpty()) {
                lead.append('\n');
            }
            lead.append(text);
            segments.addAll(segments(child, baseUrl));
            paragraphs++;
            if (lead.length() >= 240 || paragraphs >= 3) {
                break;
            }
        }
        String result = lead.toString().trim();
        if (result.length() > 900) {
            result = result.substring(0, 900) + "…";
        }
        return result;
    }

    private static List<WikiCard.Segment> segments(Element element, String baseUrl) {
        List<WikiCard.Segment> segments = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        append(element, baseUrl, segments, buffer);
        flush(segments, buffer);
        return merge(segments);
    }

    private static void append(Node node, String baseUrl, List<WikiCard.Segment> segments,
                               StringBuilder buffer) {
        if (node instanceof TextNode textNode) {
            buffer.append(textNode.text());
            return;
        }
        if (!(node instanceof Element element)) {
            return;
        }
        String tag = element.tagName().toLowerCase(Locale.ROOT);
        if (tag.equals("script") || tag.equals("style")) {
            return;
        }
        if (tag.equals("br")) {
            buffer.append('\n');
            return;
        }
        if (tag.equals("img")) {
            String alt = element.attr("alt");
            if (!alt.isBlank()) {
                buffer.append(alt);
            }
            return;
        }
        if (tag.equals("a")) {
            String text = element.text().trim();
            String href = absoluteUrl(element, baseUrl);
            if (text.isEmpty() || href == null) {
                buffer.append(text);
                return;
            }
            flush(segments, buffer);
            LinkInfo info = classify(href, baseUrl);
            segments.add(new WikiCard.Segment(text, href, info.internal, info.pageTitle));
            return;
        }
        for (Node child : element.childNodes()) {
            append(child, baseUrl, segments, buffer);
        }
    }

    private static void flush(List<WikiCard.Segment> segments, StringBuilder buffer) {
        if (buffer.length() == 0) {
            return;
        }
        String text = clean(buffer.toString());
        buffer.setLength(0);
        if (!text.isEmpty()) {
            segments.add(new WikiCard.Segment(text, null, false, null));
        }
    }

    private static List<WikiCard.Segment> merge(List<WikiCard.Segment> segments) {
        List<WikiCard.Segment> merged = new ArrayList<>();
        for (WikiCard.Segment segment : segments) {
            if (segment.text().isEmpty()) {
                continue;
            }
            if (!merged.isEmpty()) {
                WikiCard.Segment previous = merged.get(merged.size() - 1);
                if (!previous.isLink() && !segment.isLink()) {
                    merged.set(merged.size() - 1, new WikiCard.Segment(
                            (previous.text() + " " + segment.text()).trim(), null, false, null));
                    continue;
                }
            }
            merged.add(segment);
        }
        return merged;
    }

    private static String bestImageUrl(Element image, String baseUrl) {
        String srcset = image.attr("srcset");
        if (srcset != null && !srcset.isBlank()) {
            String best = null;
            for (String candidate : srcset.split(",")) {
                String url = candidate.trim().split("\\s+")[0];
                if (!url.isBlank()) {
                    best = url;
                }
            }
            if (best != null) {
                if (best.startsWith("/")) {
                    best = baseUrl + best;
                }
                if (best.startsWith("http://") || best.startsWith("https://")) {
                    return best;
                }
            }
        }
        String url = absoluteUrl(image, baseUrl);
        if (url != null) {
            // MediaWiki renders infobox thumbnails at 250px. Ask for a larger thumbnail
            // while keeping the same crop and displayed card size.
            url = url.replaceFirst("/\\d+px-", "/500px-");
        }
        return url;
    }

    private static String absoluteUrl(Element element, String baseUrl) {
        String href = element.absUrl("href");
        if (href == null || href.isBlank()) {
            href = element.absUrl("src");
        }
        if (href == null || href.isBlank()) {
            href = element.attr("href");
            if (href.isBlank()) {
                href = element.attr("src");
            }
            if (href.startsWith("/")) {
                href = baseUrl + href;
            } else if (href.startsWith("http://") || href.startsWith("https://")) {
                return href;
            } else if (!href.isBlank()) {
                return null;
            }
        }
        if (href == null || href.isBlank()) {
            return null;
        }
        return href.replace(" ", "%20");
    }

    private record LinkInfo(boolean internal, String pageTitle) {
    }

    private static LinkInfo classify(String url, String baseUrl) {
        String lower = url.toLowerCase(Locale.ROOT);
        String wikiHost = host(baseUrl);
        boolean internal = lower.startsWith("http://" + wikiHost) || lower.startsWith("https://" + wikiHost)
                || lower.startsWith("/wiki/") || lower.startsWith("/index.php?title=");
        if (!internal) {
            return new LinkInfo(false, null);
        }
        String pageTitle = null;
        int wikiIndex = lower.indexOf("/wiki/");
        if (wikiIndex >= 0) {
            String raw = url.substring(wikiIndex + "/wiki/".length());
            int cut = raw.indexOf('#');
            if (cut >= 0) {
                raw = raw.substring(0, cut);
            }
            pageTitle = decodeTitle(raw);
        } else {
            int titleIndex = lower.indexOf("title=");
            if (titleIndex >= 0) {
                String raw = url.substring(titleIndex + "title=".length());
                int amp = raw.indexOf('&');
                if (amp >= 0) {
                    raw = raw.substring(0, amp);
                }
                pageTitle = decodeTitle(raw);
            }
        }
        return new LinkInfo(true, pageTitle);
    }

    private static String decodeTitle(String raw) {
        try {
            String decoded = URLDecoder.decode(raw.replace('_', ' '), StandardCharsets.UTF_8);
            return decoded.trim();
        } catch (IllegalArgumentException ignored) {
            return raw.replace('_', ' ').trim();
        }
    }

    private static String host(String baseUrl) {
        try {
            return java.net.URI.create(baseUrl).getHost();
        } catch (RuntimeException ignored) {
            return "wiki.ria.red";
        }
    }

    private static String clean(String text) {
        return text == null ? "" : text.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    }
}
