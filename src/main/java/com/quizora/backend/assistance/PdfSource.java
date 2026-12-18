package com.quizora.backend.assistance;

import static com.quizora.backend.common.ApiErrors.invalid;

import java.io.IOException;
import java.io.Writer;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
class PdfSource {
    private static final int TEXT_LIMIT = 20000;
    record Extract(String filename, String text) {}

    Extract read(MultipartFile file) {
        String filename = Uploads.name(file, ".pdf");
        try (var document = Loader.loadPDF(file.getBytes())) {
            if (document.isEncrypted()) throw invalid("Utilisez un PDF non chiffré.");
            var extractor = new PDFTextStripper();
            extractor.setEndPage(Math.min(20, document.getNumberOfPages()));
            var collected = new StringBuilder();
            Writer limited = new Writer() {
                @Override
                public void write(char[] chars, int offset, int length) throws IOException {
                    int available = Math.min(length, TEXT_LIMIT - collected.length());
                    collected.append(chars, offset, available);
                    if (available < length) throw new TextLimit();
                }

                @Override public void flush() {}
                @Override public void close() {}
            };
            try {
                extractor.writeText(document, limited);
            } catch (TextLimit ignored) {
                // The teaching prompt uses a bounded extract.
            }
            String text = collected.toString().strip();
            if (text.length() < 30) throw invalid("Le PDF doit contenir du texte sélectionnable. Les scans nécessitent un OCR préalable.");
            return new Extract(filename, text);
        } catch (IOException exception) {
            throw invalid("Le PDF est illisible ou protégé.");
        }
    }

    private static class TextLimit extends IOException {}
}
