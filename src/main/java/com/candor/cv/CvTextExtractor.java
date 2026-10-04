package com.candor.cv;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.candor.common.ApiException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.stereotype.Component;

/**
 * Turns an uploaded CV into plain text. The file type is decided by its
 * extension and then confirmed by its first bytes, so a renamed file is
 * rejected cleanly instead of reaching a parser that doesn't expect it.
 * Only the extracted text is kept — the original file is never stored.
 */
@Component
public class CvTextExtractor {

    static final int MAX_TEXT_LENGTH = 60_000;
    static final int MAX_PDF_PAGES = 20;

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\u00A0]+");
    private static final Pattern HYPHENATED_LINE_BREAK = Pattern.compile("(\\p{L})-\\n(\\p{L})");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{3,}");

    public String extract(byte[] content, String filename) {
        String extension = extension(filename);
        String raw = switch (extension) {
            case "pdf" -> {
                requireSignature(content, new byte[]{'%', 'P', 'D', 'F'}, "That file is not a valid PDF.");
                yield pdf(content);
            }
            case "docx" -> {
                requireSignature(content, new byte[]{'P', 'K'}, "That file is not a valid DOCX document.");
                yield docx(content);
            }
            case "txt", "md" -> decodeUtf8(content);
            case "doc" -> throw ApiException.badRequest("unsupported_file",
                    "Old .doc files are not supported. Open it in Word or Google Docs and save it as .docx or PDF.");
            default -> throw ApiException.badRequest("unsupported_file",
                    "Unsupported file type. Upload a PDF, DOCX or TXT file.");
        };
        String text = clean(raw);
        if (text.isEmpty()) {
            throw ApiException.badRequest("no_text", "No text could be read from that file. If it is a scanned "
                    + "image, export a text-based PDF or DOCX instead.");
        }
        return requireLength(text);
    }

    /** Normalizes line endings and spacing, re-joins words hyphenated across lines, drops control characters. */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replace("\r\n", "\n").replace('\r', '\n');
        s = CONTROL_CHARS.matcher(s).replaceAll("");
        s = SPACES.matcher(s).replaceAll(" ");
        s = HYPHENATED_LINE_BREAK.matcher(s).replaceAll("$1$2");
        s = Arrays.stream(s.split("\n", -1)).map(line -> line.strip()).collect(Collectors.joining("\n"));
        s = BLANK_LINES.matcher(s).replaceAll("\n\n");
        return s.strip();
    }

    static String requireLength(String text) {
        if (text.length() > MAX_TEXT_LENGTH) {
            throw ApiException.badRequest("cv_too_long", "That CV has more than " + MAX_TEXT_LENGTH
                    + " characters of text. Trim it down — no recruiter reads that much.");
        }
        return text;
    }

    private static String pdf(byte[] content) {
        try (PDDocument document = Loader.loadPDF(content)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setEndPage(Math.min(document.getNumberOfPages(), MAX_PDF_PAGES));
            return stripper.getText(document);
        } catch (InvalidPasswordException e) {
            throw ApiException.badRequest("protected_file",
                    "That PDF is password-protected. Remove the password and upload it again.");
        } catch (IOException | RuntimeException e) {
            throw ApiException.badRequest("unreadable_file", "That PDF could not be read. Try exporting it again.");
        }
    }

    private static String docx(byte[] content) {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(content));
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            return extractor.getText();
        } catch (IOException | RuntimeException e) {
            throw ApiException.badRequest("unreadable_file",
                    "That DOCX file could not be read. Try saving it again from Word or Google Docs.");
        }
    }

    private static String decodeUtf8(byte[] content) {
        String text = new String(content, StandardCharsets.UTF_8);
        return text.startsWith("﻿") ? text.substring(1) : text;
    }

    private static void requireSignature(byte[] content, byte[] signature, String message) {
        if (content.length < signature.length) {
            throw ApiException.badRequest("invalid_file", message);
        }
        for (int i = 0; i < signature.length; i++) {
            if (content[i] != signature[i]) {
                throw ApiException.badRequest("invalid_file", message);
            }
        }
    }

    private static String extension(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
