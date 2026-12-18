package com.quizora.backend.assistance;

import static com.quizora.backend.common.ApiErrors.invalid;

import java.io.*;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.quizora.backend.quiz.QuizContent;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;

@Component
class ExcelQuestions {
    static final String MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final List<String> HEADERS = List.of("enonce", "choix1", "choix2", "choix3", "choix4",
            "choix5", "choix6", "choix7", "choix8", "corrects", "points");
    private static final int MAX_ROWS = 100;
    private final Proposals proposals;

    ExcelQuestions(Proposals proposals) {
        this.proposals = proposals;
        ZipSecureFile.setMaxEntrySize(16L * 1024 * 1024);
        ZipSecureFile.setMaxFileCount(200);
    }

    byte[] template() throws IOException {
        try (var workbook = new XSSFWorkbook(); var result = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Questions");
            var header = sheet.createRow(0);
            for (int i = 0; i < HEADERS.size(); i++) {
                header.createCell(i).setCellValue(HEADERS.get(i));
                sheet.setColumnWidth(i, i == 0 ? 10000 : 4300);
            }
            sheet.createFreezePane(0, 1);
            workbook.write(result);
            return result.toByteArray();
        }
    }

    Proposals.Preview read(java.util.UUID owner, MultipartFile file) {
        String filename = Uploads.name(file, ".xlsx");
        try (var stream = file.getInputStream(); var workbook = new XSSFWorkbook(stream)) {
            if (workbook.getNumberOfSheets() == 0) throw invalid("Le classeur ne contient aucune feuille.");
            var sheet = workbook.getSheetAt(0);
            if (sheet.getLastRowNum() > MAX_ROWS) throw invalid("Le modèle accepte 100 lignes de questions au maximum.");
            var format = new DataFormatter(Locale.ROOT);
            var questions = new ArrayList<QuizContent.Question>();
            var errors = new ArrayList<Proposals.RowError>();
            try {
                var header = sheet.getRow(0);
                for (int i = 0; i < HEADERS.size(); i++) {
                    if (!HEADERS.get(i).equals(value(header, i, format))) throw invalid("En-têtes du modèle .xlsx requis.");
                }
            } catch (ResponseStatusException exception) {
                return proposals.preview(owner, Proposals.Source.EXCEL, filename, List.of(),
                        List.of(new Proposals.RowError(1, exception.getReason())));
            }
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                var row = sheet.getRow(i);
                if (row == null) continue;
                try {
                    var question = readRow(row, format);
                    if (question != null) {
                        proposals.validate(question);
                        questions.add(question);
                    }
                } catch (ResponseStatusException exception) {
                    errors.add(new Proposals.RowError(i + 1, exception.getReason()));
                } catch (NumberFormatException exception) {
                    errors.add(new Proposals.RowError(i + 1, "Les indices et les points doivent être des entiers."));
                }
            }
            if (questions.isEmpty() && errors.isEmpty()) errors.add(new Proposals.RowError(2, "Saisissez au moins une question."));
            return proposals.preview(owner, Proposals.Source.EXCEL, filename, questions, errors);
        } catch (IOException | org.apache.poi.openxml4j.exceptions.OpenXML4JRuntimeException | IllegalArgumentException exception) {
            throw invalid("Le classeur .xlsx est illisible ou dépasse les limites de traitement.");
        }
    }

    private QuizContent.Question readRow(Row row, DataFormatter format) {
        var values = new ArrayList<String>();
        for (int i = 0; i < HEADERS.size(); i++) values.add(value(row, i, format));
        if (values.stream().allMatch(String::isBlank)) return null;
        var choices = new ArrayList<String>();
        boolean blankChoice = false;
        for (int i = 1; i <= 8; i++) {
            String choice = values.get(i);
            if (choice.isBlank()) {
                blankChoice = true;
            } else {
                if (blankChoice) throw invalid("Les choix doivent être consécutifs à partir de choix1.");
                choices.add(choice);
            }
        }
        Set<Integer> correct = new LinkedHashSet<>();
        for (String index : values.get(9).split(",", -1)) {
            int position = Integer.parseInt(index.strip());
            if (position < 1) throw invalid("Les bonnes réponses sont numérotées à partir de 1.");
            correct.add(position - 1);
        }
        int points = values.get(10).isBlank() ? 1 : Integer.parseInt(values.get(10));
        return new QuizContent.Question(values.getFirst(), QuizContent.Type.MCQ, choices, correct, points);
    }

    private String value(Row row, int index, DataFormatter format) {
        if (row == null) return "";
        var cell = row.getCell(index);
        if (cell != null && cell.getCellType() == CellType.FORMULA) throw invalid("Remplacez les formules par leurs valeurs.");
        return format.formatCellValue(cell).strip();
    }
}
