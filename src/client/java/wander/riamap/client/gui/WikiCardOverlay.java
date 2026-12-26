package wander.riamap.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import wander.riamap.client.RiaMapClient;
import wander.riamap.client.render.WikiImageRepository;
import wander.riamap.wiki.WikiCard;
import wander.riamap.wiki.WikiClient;
import wander.riamap.wiki.WikiCardTheme;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Renders the RIA wiki "card" as an in-game overlay anchored to the right edge of the map. */
public final class WikiCardOverlay {
    private static final int PANEL_WIDTH = 240;
    private static final int PANEL_MAX_HEIGHT = 340;
    private static final int HEADER_HEIGHT = 26;

    private static final int LINE_HEIGHT = 9;
    private static final int ACCENT = 0xFFC0504D;
    private static final int ACCENT_DARK = 0xFF9B3F3C;
    private static final int PAPER = 0xFFF7F4EE;
    private static final int BORDER = 0xFF8C8579;
    private static final int TEXT = 0xFF202020;
    private static final int MUTED = 0xFF6A6258;
    private static final int LINK = 0xFF2F6FCB;
    private static final int WHITE = 0xFFFFFFFF;

    private final RiaMapClient client;
    private final List<LinkHit> linkHits = new ArrayList<>();
    private final List<ButtonHit> buttonHits = new ArrayList<>();

    private WikiCard card;
    private WikiCardTheme theme = WikiCardTheme.forIcon(null);
    private String themeIcon = "";
    private String requestedTitle = "";
    private boolean loading;
    private String error;
    private int scroll;
    private int contentHeight;
    private int bodyTop;
    private int bodyBottom;
    private int panelX;
    private int panelY;
    private int panelWidth;
    private int panelHeight;
    private int titleX0;
    private int titleX1;
    private int titleY0;
    private int titleY1;

    private record LinkHit(int x0, int y0, int x1, int y1, WikiCard.Segment segment) {
        boolean contains(double x, double y) {
            return x >= x0 && x <= x1 && y >= y0 && y <= y1;
        }
    }

    private record ButtonHit(String action, int x0, int y0, int x1, int y1) {
        boolean contains(double x, double y) {
            return x >= x0 && x <= x1 && y >= y0 && y <= y1;
        }
    }

    public WikiCardOverlay(RiaMapClient client) {
        this.client = client;
    }

    public boolean isOpen() {
        return card != null || loading;
    }

    public boolean isOver(double mouseX, double mouseY) {
        return isOpen() && mouseX >= panelX && mouseX <= panelX + panelWidth
                && mouseY >= panelY && mouseY <= panelY + panelHeight;
    }

    public WikiCard card() {
        return card;
    }

    public void open(String title) {
        open(title, "");
    }

    public void open(String title, String icon) {
        String page = title == null ? "" : title.trim();
        if (page.isEmpty()) {
            return;
        }
        if (card != null && page.equals(card.pageTitle()) && !loading) {
            return;
        }
        requestedTitle = page;
        themeIcon = icon == null ? "" : icon;
        theme = WikiCardTheme.forIcon(themeIcon);
        loading = true;
        error = null;
        scroll = 0;
        WikiCard loadingCard = new WikiCard(page, "", page, client.wiki().baseUrl(), List.of(),
                "", List.of(), null, false, "");
        card = loadingCard;
        client.wiki().card(page).whenComplete((result, failure) -> client.execute(() -> {
            loading = false;
            if (failure != null) {
                error = "Wiki 请求失败：" + failure.getMessage();
                return;
            }
            card = result;
            if (themeIcon.isBlank()) {
                theme = WikiCardTheme.forLevelText(levelText(result));
            }
        }));
    }

    public void close() {
        card = null;
        loading = false;
        error = null;
    }

    public void render(GuiGraphicsExtractor graphics, int screenWidth, int screenHeight,
                       int mouseX, int mouseY) {
        if (!isOpen()) {
            return;
        }
        linkHits.clear();
        buttonHits.clear();
        panelWidth = Math.min(PANEL_WIDTH, screenWidth - 24);
        panelHeight = Math.min(PANEL_MAX_HEIGHT, screenHeight - 44);
        panelX = screenWidth - panelWidth - 20;
        panelY = 30;
        if (panelX < 4) {
            panelX = 4;
        }
        Font font = client.font();

        graphics.fill(panelX + 3, panelY + 3, panelX + panelWidth + 3, panelY + panelHeight + 3,
                0x60000000);
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, theme.paper());
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + 1, theme.border());
        graphics.fill(panelX, panelY + panelHeight - 1, panelX + panelWidth, panelY + panelHeight, theme.border());
        graphics.fill(panelX, panelY, panelX + 1, panelY + panelHeight, theme.border());
        graphics.fill(panelX + panelWidth - 1, panelY, panelX + panelWidth, panelY + panelHeight, theme.border());
        for (int i = 0; i < HEADER_HEIGHT; i++) {
            graphics.fill(panelX, panelY + i, panelX + panelWidth, panelY + i + 1,
                    theme.lerpHeader(i / (float) (HEADER_HEIGHT - 1)));
        }

        String title = card == null ? requestedTitle : card.title();
        if (title == null || title.isBlank()) {
            title = requestedTitle;
        }
        String clippedTitle = trim(font, title, panelWidth - 44);
        riaCentered(graphics, font, clippedTitle, panelX + panelWidth / 2, panelY + 9, theme.headerText());
        titleX0 = panelX + 4;
        titleX1 = panelX + panelWidth - 24;
        titleY0 = panelY + 4;
        titleY1 = panelY + HEADER_HEIGHT - 3;
        drawButton(graphics, font, "x", panelX + panelWidth - 20, panelY + 6, 14, 14, "close",
                mouseX, mouseY, 0x40FFFFFF, theme.headerText());

        bodyTop = panelY + HEADER_HEIGHT + 4;
        bodyBottom = panelY + panelHeight - 4;
        graphics.enableScissor(panelX + 5, bodyTop, panelX + panelWidth - 5, bodyBottom);
        int y = bodyTop - scroll;
        int left = panelX + 9;
        int contentWidth = panelWidth - 18;
        if (card != null && card.subtitle() != null && !card.subtitle().isBlank()) {
            riaCentered(graphics, font, card.subtitle(), panelX + panelWidth / 2, y + 2, theme.accent());
            graphics.fill(panelX + 20, y + 14, panelX + panelWidth - 20, y + 15, 0x50C0504D);
            y += 18;
        }
        if (loading) {
            riaText(graphics, font, "正在读取 Wiki 卡片…", left, y + 4, MUTED);
            y += 18;
        } else if (card == null || !card.found()) {
            String message = error != null ? error : (card == null ? "没有卡片" : card.note());
            if (message == null || message.isBlank()) {
                message = "Wiki 中没有找到这个页面";
            }
            y = drawWrapped(graphics, font, message, left, y, contentWidth, TEXT);
            y += 4;
            y = drawLinkButton(graphics, font, "在 Wiki 中搜索", panelX + 10, y, "search",
                    mouseX, mouseY);
            y += 4;
            if (card != null && card.pageUrl() != null) {
                drawUrl(graphics, font, card.pageUrl(), left, y, contentWidth);
                y += 14;
            }
        } else {
            if (card.imageUrl() != null && !card.imageUrl().isBlank()) {
                WikiImageRepository.TextureInfo image = client.wikiImages().texture(card.imageUrl());
                if (image != null && image.width() > 0 && image.height() > 0) {
                    double factor = Math.min(contentWidth / (double) image.width(),
                            110.0 / image.height());
                    int imageWidth = Math.max(1, (int) Math.round(image.width() * factor));
                    int imageHeight = Math.max(1, (int) Math.round(image.height() * factor));
                    int imageX = left + (contentWidth - imageWidth) / 2;
                    Identifier id = image.id();
                    graphics.blit(id, imageX, y, imageX + imageWidth, y + imageHeight,
                            0.0f, 1.0f, 0.0f, 1.0f);
                    y += imageHeight + 5;
                }
            }
            for (WikiCard.Section section : card.sections()) {
                if (section.header() != null && !section.header().isBlank()) {
                    y += 2;
                    riaText(graphics, font, section.header(), left, y, theme.accentDark());
                    graphics.fill(left, y + 10, left + contentWidth, y + 11, 0x40C0504D);
                    y += 14;
                }
                for (WikiCard.Row row : section.rows()) {
                    String label = row.label();
                    if (label != null && !label.isBlank()) {
                        riaText(graphics, font, label, left, y, MUTED);
                    }
                    int valueX = left + Math.min(86, contentWidth / 3);
                    int valueWidth = left + contentWidth - valueX;
                    if (label != null && !label.isBlank()
                            && font.width(label) > valueX - left - 2) {
                        y += LINE_HEIGHT + 1;
                        valueX = left;
                        valueWidth = contentWidth;
                    }
                    int endY = drawSegments(graphics, font, row.segments(), valueX, y, valueWidth,
                            true, mouseX, mouseY);
                    if (endY == y) {
                        y += LINE_HEIGHT + 2;
                    } else {
                        y = endY + 2;
                    }
                }
                y += 4;
            }
            if (card.lead() != null && !card.lead().isBlank()) {
                y += 2;
                riaText(graphics, font, "简介", left, y, theme.accentDark());
                graphics.fill(left, y + 10, left + contentWidth, y + 11, 0x40C0504D);
                y += 14;
                y = drawSegments(graphics, font, card.leadSegments(), left, y, contentWidth,
                        true, mouseX, mouseY) + 4;
            }
        }
        contentHeight = Math.max(0, y + scroll - bodyTop);
        graphics.disableScissor();

        if (contentHeight > bodyBottom - bodyTop) {
            int barHeight = Math.max(12, (bodyBottom - bodyTop) * (bodyBottom - bodyTop) / contentHeight);
            int maxScroll = Math.max(1, contentHeight - (bodyBottom - bodyTop));
            int barY = bodyTop + (bodyBottom - bodyTop - barHeight) * scroll / maxScroll;
            graphics.fill(panelX + panelWidth - 4, bodyTop, panelX + panelWidth - 2, bodyBottom, 0x20000000);
            graphics.fill(panelX + panelWidth - 4, barY, panelX + panelWidth - 2, barY + barHeight, 0x80C0504D);
        }
    }

    private int drawSegments(GuiGraphicsExtractor graphics, Font font, List<WikiCard.Segment> segments,
                             int x, int y, int width, boolean linkify, int mouseX, int mouseY) {
        int cursorX = x;
        int cursorY = y;
        boolean drew = false;
        for (WikiCard.Segment segment : segments) {
            String text = segment.text();
            if (text == null || text.isEmpty()) {
                continue;
            }
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < text.length(); ) {
                int codePoint = text.codePointAt(i);
                String piece = new String(Character.toChars(codePoint));
                i += Character.charCount(codePoint);
                if (piece.equals("\n")) {
                    drawPiece(graphics, font, line.toString(), cursorX, cursorY, segment, linkify,
                            mouseX, mouseY);
                    cursorX = x;
                    cursorY += LINE_HEIGHT;
                    line.setLength(0);
                    drew = true;
                    continue;
                }
                int pieceWidth = font.width(piece);
                if (cursorX + font.width(line.toString()) + pieceWidth > x + width
                        && line.length() > 0) {
                    drawPiece(graphics, font, line.toString(), cursorX, cursorY, segment, linkify,
                            mouseX, mouseY);
                    cursorX = x;
                    cursorY += LINE_HEIGHT;
                    line.setLength(0);
                }
                line.append(piece);
            }
            if (line.length() > 0) {
                drawPiece(graphics, font, line.toString(), cursorX, cursorY, segment, linkify,
                        mouseX, mouseY);
                cursorX += font.width(line.toString());
                drew = true;
            }
        }
        return drew ? cursorY + LINE_HEIGHT : y;
    }

    private void drawPiece(GuiGraphicsExtractor graphics, Font font, String text, int x, int y,
                           WikiCard.Segment segment, boolean linkify, int mouseX, int mouseY) {
        if (text.isEmpty()) {
            return;
        }
        int width = font.width(text);
        if (linkify && segment.isLink()) {
            boolean hovered = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + LINE_HEIGHT;
            int color = hovered ? theme.accent() : theme.link();
            riaText(graphics, font, text, x, y, color);
            graphics.fill(x, y + 9, x + width, y + 10, color);
            linkHits.add(new LinkHit(x, y, x + width, y + LINE_HEIGHT, segment));
        } else {
            riaText(graphics, font, text, x, y, TEXT);
        }
    }

    private static void riaText(GuiGraphicsExtractor graphics, Font font, String text, int x, int y, int color) {
        if (text != null && !text.isEmpty()) {
            graphics.text(font, text, x, y, color, false);
        }
    }

    private static void riaCentered(GuiGraphicsExtractor graphics, Font font, String text, int centerX, int y, int color) {
        if (text != null && !text.isEmpty()) {
            graphics.text(font, text, centerX - font.width(text) / 2, y, color, false);
        }
    }

    private int drawWrapped(GuiGraphicsExtractor graphics, Font font, String text, int x, int y,
                            int width, int color) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            String piece = new String(Character.toChars(codePoint));
            i += Character.charCount(codePoint);
            if (font.width(line.toString()) + font.width(piece) > width && line.length() > 0) {
                riaText(graphics, font, line.toString(), x, y, color);
                y += LINE_HEIGHT;
                line.setLength(0);
            }
            line.append(piece);
        }
        if (line.length() > 0) {
            riaText(graphics, font, line.toString(), x, y, color);
            y += LINE_HEIGHT;
        }
        return y;
    }

    private int drawLinkButton(GuiGraphicsExtractor graphics, Font font, String label, int x, int y,
                               String action, int mouseX, int mouseY) {
        int width = font.width(label) + 10;
        boolean hovered = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + 13;
        graphics.fill(x, y, x + width, y + 13, hovered ? 0xFFE8DFD4 : 0xFFEFE8DE);
        graphics.fill(x, y, x + width, y + 1, theme.border());
        riaText(graphics, font, label, x + 5, y + 3, hovered ? theme.accent() : theme.link());
        buttonHits.add(new ButtonHit(action, x, y, x + width, y + 13));
        return y + 15;
    }

    private int drawFooterButton(GuiGraphicsExtractor graphics, Font font, String label, int x, int y,
                                 String action, int mouseX, int mouseY) {
        int width = font.width(label) + 10;
        boolean hovered = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + 14;
        graphics.fill(x, y, x + width, y + 14, hovered ? 0xFFE8DFD4 : 0xFFEFE8DE);
        graphics.fill(x, y, x + width, y + 1, theme.border());
        riaText(graphics, font, label, x + 5, y + 3, hovered ? theme.accent() : theme.link());
        buttonHits.add(new ButtonHit(action, x, y, x + width, y + 14));
        return x + width;
    }

    private void drawButton(GuiGraphicsExtractor graphics, Font font, String label, int x, int y,
                            int width, int height, String action, int mouseX, int mouseY, int background,
                            int textColor) {
        boolean hovered = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
        graphics.fill(x, y, x + width, y + height, hovered ? 0x80FFFFFF : background);
        riaCentered(graphics, font, label, x + width / 2, y + 3, textColor);
        buttonHits.add(new ButtonHit(action, x, y, x + width, y + height));
    }

    private static String levelText(WikiCard card) {
        if (card == null) {
            return "";
        }
        for (WikiCard.Section section : card.sections()) {
            for (WikiCard.Row row : section.rows()) {
                if (row.label() != null && row.label().contains("等级")) {
                    return row.plainText();
                }
            }
        }
        return "";
    }

    private void drawUrl(GuiGraphicsExtractor graphics, Font font, String url, int x, int y, int width) {
        String text = trim(font, url, width);
        riaText(graphics, font, text, x, y, MUTED);
    }

    /** Returns true when the click was consumed. */
    public boolean click(double mouseX, double mouseY, int button) {
        if (!isOpen() || button != 0) {
            return false;
        }
        if (card != null && mouseX >= titleX0 && mouseX <= titleX1
                && mouseY >= titleY0 && mouseY <= titleY1) {
            String url = card.pageUrl() != null && !card.pageUrl().isBlank()
                    ? card.pageUrl()
                    : WikiClient.pageUrl(client.wiki().baseUrl(), requestedTitle);
            if (url != null && !url.isBlank()) {
                ConfirmLinkScreen.confirmLinkNow(Minecraft.getInstance().gui.screen(),
                        URI.create(url), true);
            }
            return true;
        }
        for (ButtonHit hit : buttonHits) {
            if (!hit.contains(mouseX, mouseY)) {
                continue;
            }
            switch (hit.action()) {
                case "close" -> close();
                case "browser" -> openUrl(card != null && card.pageUrl() != null
                        ? card.pageUrl() : requestedTitle);
                case "search" -> openUrl(client.wiki().baseUrl() + "/index.php?search="
                        + encode(requestedTitle));
                default -> {
                }
            }
            return true;
        }
        for (LinkHit hit : linkHits) {
            if (!hit.contains(mouseX, mouseY)) {
                continue;
            }
            WikiCard.Segment segment = hit.segment();
            if (segment.url() != null && !segment.url().isBlank()) {
                RiaMapClient.LOGGER.info("RIA wiki link clicked: {}", segment.url());
                openUrl(segment.url());
            } else if (segment.internal() && segment.pageTitle() != null) {
                openUrl(WikiClient.pageUrl(client.wiki().baseUrl(), segment.pageTitle()));
            }
            return true;
        }
        return mouseX >= panelX && mouseX <= panelX + panelWidth
                && mouseY >= panelY && mouseY <= panelY + panelHeight;
    }

    public boolean scroll(double mouseX, double mouseY, double amount) {
        if (!isOpen()) {
            return false;
        }
        if (mouseX < panelX || mouseX > panelX + panelWidth
                || mouseY < bodyTop || mouseY > bodyBottom) {
            return false;
        }
        int max = Math.max(0, contentHeight - (bodyBottom - bodyTop));
        scroll = Math.max(0, Math.min(max, scroll - (int) Math.round(amount * 14)));
        return true;
    }

    private void openUrl(String url) {
        try {
            URI uri = URI.create(url);
            try {
                Class<?> utilClass = Class.forName("net.minecraft.Util");
                Object platform = utilClass.getMethod("getPlatform").invoke(null);
                platform.getClass().getMethod("openUri", URI.class).invoke(platform, uri);
                return;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Fall through to the AWT browser opener.
            }
            java.awt.Desktop.getDesktop().browse(uri);
        } catch (Throwable failure) {
            error = "无法打开链接：" + url;
        }
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    private static String trim(Font font, String text, int width) {
        if (text == null) {
            return "";
        }
        if (font.width(text) <= width) {
            return text;
        }
        String ellipsis = "…";
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            if (font.width(builder.toString() + text.charAt(i) + ellipsis) > width) {
                break;
            }
            builder.append(text.charAt(i));
        }
        return builder + ellipsis;
    }
}
