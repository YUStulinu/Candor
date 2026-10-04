package com.candor.cv;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.candor.common.ApiException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CvTextExtractorTest {

    private final CvTextExtractor extractor = new CvTextExtractor();

    @Test
    void readsPlainTextAndDropsAByteOrderMark() {
        byte[] content = ("﻿Ana Pop\r\nSkills:   Java\t\tSQL\r\n\r\n\r\n\r\nEducation")
                .getBytes(StandardCharsets.UTF_8);

        assertThat(extractor.extract(content, "cv.TXT")).isEqualTo("Ana Pop\nSkills: Java SQL\n\nEducation");
    }

    @Test
    void readsAPdf() throws IOException {
        assertThat(extractor.extract(pdf("Ana Pop - Backend Developer"), "cv.pdf")).contains("Ana Pop - Backend Developer");
    }

    @Test
    void readsADocx() throws IOException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("Experiență profesională");
            doc.createParagraph().createRun().setText("Java, Spring Boot");
            doc.write(out);
            assertThat(extractor.extract(out.toByteArray(), "cv.docx"))
                    .contains("Experiență profesională").contains("Java, Spring Boot");
        }
    }

    @Test
    void rejectsAFileWhoseContentDoesNotMatchItsExtension() {
        byte[] notAPdf = "just text".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> extractor.extract(notAPdf, "cv.pdf"))
                .isInstanceOf(ApiException.class).hasMessageContaining("not a valid PDF");
        assertThatThrownBy(() -> extractor.extract(notAPdf, "cv.docx"))
                .isInstanceOf(ApiException.class).hasMessageContaining("not a valid DOCX");
    }

    @Test
    void explainsUnsupportedFormats() {
        assertThatThrownBy(() -> extractor.extract(new byte[]{1, 2, 3}, "cv.doc"))
                .isInstanceOf(ApiException.class).hasMessageContaining(".docx or PDF");
        assertThatThrownBy(() -> extractor.extract(new byte[]{1, 2, 3}, "photo.png"))
                .isInstanceOf(ApiException.class).hasMessageContaining("Unsupported file type");
    }

    @Test
    void rejectsAFileWithNoText() {
        assertThatThrownBy(() -> extractor.extract("   \n  ".getBytes(StandardCharsets.UTF_8), "cv.txt"))
                .isInstanceOf(ApiException.class).hasMessageContaining("No text could be read");
    }

    @Test
    void cleaningRejoinsHyphenatedWordsAndRemovesControlCharacters() {
        assertThat(CvTextExtractor.clean("devel-\noper\u0000 at  Acme")).isEqualTo("developer at Acme");
        assertThat(CvTextExtractor.clean("2019-\n2021")).as("number ranges stay split").isEqualTo("2019-\n2021");
    }

    private static byte[] pdf(String line) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(72, 700);
                content.showText(line);
                content.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
