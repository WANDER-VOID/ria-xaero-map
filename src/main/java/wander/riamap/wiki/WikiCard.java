package wander.riamap.wiki;

import java.util.List;

/** A wiki page distilled into a card that can be drawn in-game. */
public record WikiCard(String title, String subtitle, String pageTitle, String pageUrl,
                       List<Section> sections, String lead, List<Segment> leadSegments,
                       String imageUrl, boolean found, String note) {

    public WikiCard {
        sections = sections == null ? List.of() : List.copyOf(sections);
        leadSegments = leadSegments == null ? List.of() : List.copyOf(leadSegments);
    }

    /** A piece of text, optionally a clickable link. */
    public record Segment(String text, String url, boolean internal, String pageTitle) {
        public boolean isLink() {
            return url != null && !url.isBlank();
        }
    }

    public record Row(String label, List<Segment> segments) {
        public Row {
            segments = segments == null ? List.of() : List.copyOf(segments);
        }

        public String plainText() {
            StringBuilder builder = new StringBuilder();
            for (Segment segment : segments) {
                builder.append(segment.text());
            }
            return builder.toString().trim();
        }
    }

    public record Section(String header, List<Row> rows) {
        public Section {
            rows = rows == null ? List.of() : List.copyOf(rows);
        }
    }

    public static WikiCard notFound(String pageTitle, String pageUrl, String note) {
        return new WikiCard(pageTitle, "", pageTitle, pageUrl, List.of(), "", List.of(), null,
                false, note);
    }

    public boolean hasContent() {
        return found && (!sections.isEmpty() || !lead.isBlank());
    }
}
