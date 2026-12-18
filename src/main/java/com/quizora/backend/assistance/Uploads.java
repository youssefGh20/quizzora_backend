package com.quizora.backend.assistance;

import static com.quizora.backend.common.ApiErrors.invalid;
import java.util.Locale;
import org.springframework.web.multipart.MultipartFile;

final class Uploads {
    private Uploads() {}

    static String name(MultipartFile file, String extension) {
        String name = file.getOriginalFilename();
        if (file.isEmpty() || name == null || !name.toLowerCase(Locale.ROOT).endsWith(extension)) {
            throw invalid("Sélectionnez un fichier " + extension + " non vide.");
        }
        if (file.getSize() > 5 * 1024 * 1024) throw invalid("La taille du fichier est limitée à 5 Mio.");
        name = name.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "");
        return name.substring(0, Math.min(200, name.length()));
    }
}
