package wander.riamap.wiki;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WikiCardParserTest {
    @Test
    void extractsRiaInfoboxCard() throws IOException {
        String body = Files.readString(Path.of("src/test/resources/fixtures/wiki-fengmanlou.json"),
                StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        String html = root.getAsJsonObject("parse").get("text").getAsString();

        WikiCard card = new WikiCardParser().parse(html, "风满楼", "https://wiki.ria.red");
        assertEquals("风满楼", card.title());
        assertTrue(card.subtitle().contains("已共鸣"));
        assertTrue(card.found());
        assertTrue(card.lead().contains("欢迎来到风满楼"));
        assertTrue(card.pageUrl().contains("%E9%A3%8E%E6%BB%A1%E6%A5%BC"));

        Optional<WikiCard.Row> server = row(card, "服务器");
        assertTrue(server.isPresent());
        assertEquals("ZTH", server.get().plainText());

        assertEquals("零洲", row(card, "世界").orElseThrow().plainText());
        assertEquals("188", row(card, "编号").orElseThrow().plainText());
        assertEquals("白", row(card, "等级").orElseThrow().plainText());
        assertEquals("2022-08-28", row(card, "共鸣时间").orElseThrow().plainText());

        WikiCard.Row applicant = row(card, "申请者").orElseThrow();
        assertTrue(applicant.segments().stream().anyMatch(segment ->
                segment.isLink() && "用户:Yoou".equals(segment.pageTitle())));
        assertTrue(applicant.segments().stream().anyMatch(segment ->
                segment.isLink() && segment.internal()));

        assertTrue(card.sections().stream().anyMatch(section ->
                section.header().contains("共鸣地标")));
        assertFalse(card.leadSegments().isEmpty());
        assertNotNull(card.pageTitle());
    }

    private static Optional<WikiCard.Row> row(WikiCard card, String label) {
        return card.sections().stream()
                .flatMap(section -> section.rows().stream())
                .filter(row -> row.label().contains(label))
                .findFirst();
    }
}
