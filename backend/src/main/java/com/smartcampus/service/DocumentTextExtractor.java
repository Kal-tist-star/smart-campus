package com.smartcampus.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 知识库上传文件的纯文本抽取：PDF / Word(docx) / Markdown / 纯文本。
 *
 * <p>抽取结果只保留文本，图片、样式、页眉页脚不参与向量化——
 * 教务知识库需要的是制度条文与流程说明，版式没有检索价值。</p>
 */
@Slf4j
@Component
public class DocumentTextExtractor {

    /** 支持的文件类型（前端 accept 与此保持一致） */
    public static final String ACCEPT = ".pdf,.docx,.txt,.md";

    public String extract(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("上传文件为空");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        String ext = extension(name);
        try (InputStream in = file.getInputStream()) {
            String text = switch (ext) {
                case "pdf" -> fromPdf(in);
                case "docx" -> fromDocx(in);
                case "txt", "md", "markdown" -> new String(in.readAllBytes(), StandardCharsets.UTF_8);
                default -> throw new IllegalArgumentException("不支持的文件类型：" + ext
                        + "，仅支持 PDF / Word(docx) / txt / md");
            };
            String cleaned = text.replace("\r\n", "\n").replace('\u00A0', ' ').trim();
            if (cleaned.isBlank()) {
                throw new IllegalArgumentException("未能从文件中提取到文字（可能是扫描版 PDF 或纯图片文档）");
            }
            return cleaned;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.warn("文件解析失败 {}: {}", name, e.getMessage());
            throw new RuntimeException("文件解析失败：" + e.getMessage(), e);
        }
    }

    private String fromPdf(InputStream in) throws Exception {
        try (PDDocument document = PDDocument.load(in)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private String fromDocx(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (XWPFDocument document = new XWPFDocument(in)) {
            for (XWPFParagraph p : document.getParagraphs()) {
                String line = p.getText();
                if (line != null && !line.isBlank()) {
                    sb.append(line.trim()).append('\n');
                }
            }
            for (XWPFTable table : document.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    StringBuilder rowText = new StringBuilder();
                    for (XWPFTableCell cell : row.getTableCells()) {
                        String cellText = cell.getText();
                        if (cellText != null && !cellText.isBlank()) {
                            if (rowText.length() > 0) {
                                rowText.append(" | ");
                            }
                            rowText.append(cellText.trim().replace('\n', ' '));
                        }
                    }
                    if (rowText.length() > 0) {
                        sb.append(rowText).append('\n');
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
