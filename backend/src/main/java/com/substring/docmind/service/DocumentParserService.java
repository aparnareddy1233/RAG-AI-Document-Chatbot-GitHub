package com.substring.docmind.service;

import com.substring.docmind.exception.DocumentProcessingException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

@Service
public class DocumentParserService {

    private static final Logger log = LoggerFactory.getLogger(DocumentParserService.class);

    public List<Document> parse(MultipartFile file) {
        String fileName = file.getOriginalFilename() == null ? "document.pdf" : file.getOriginalFilename();
        if (file.isEmpty()) {
            throw new DocumentProcessingException("The uploaded PDF is empty.");
        }
        if (!fileName.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new DocumentProcessingException("Only PDF files are supported.");
        }

        try {
            byte[] bytes = file.getBytes();
            if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D'
                    || bytes[3] != 'F' || bytes[4] != '-') {
                throw new DocumentProcessingException("The uploaded file is not a valid PDF.");
            }

            log.info("Parsing PDF: {}, size: {} bytes", fileName, bytes.length);
            Resource resource = new ByteArrayResource(bytes) {
                @Override
                public @Nullable String getFilename() {
                    return fileName;
                }
            };

            PdfDocumentReaderConfig config = PdfDocumentReaderConfig.builder()
                    .withPageBottomMargin(0)
                    .withPageTopMargin(0)
                    .build();
            List<Document> pages = new PagePdfDocumentReader(resource, config).read();
            if (pages == null || pages.isEmpty()
                    || pages.stream().allMatch(page -> page.getText() == null || page.getText().isBlank())) {
                throw new DocumentProcessingException(
                        "No selectable text was found in this PDF. Scanned PDFs need OCR before upload.");
            }
            return pages;
        } catch (DocumentProcessingException e) {
            throw e;
        } catch (IOException e) {
            log.error("Failed to read PDF {}", fileName, e);
            throw new DocumentProcessingException("Could not read uploaded PDF: " + fileName, e);
        } catch (Exception e) {
            log.error("Failed to parse PDF {}", fileName, e);
            throw new DocumentProcessingException("Failed to parse PDF: " + fileName, e);
        }
    }
}
