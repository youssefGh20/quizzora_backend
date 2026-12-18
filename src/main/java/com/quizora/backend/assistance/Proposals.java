package com.quizora.backend.assistance;

import static com.quizora.backend.common.ApiErrors.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.quizora.backend.quiz.QuizContent.Question;
import com.quizora.backend.quiz.Quizzes;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Proposals {
    enum Source { EXCEL, AI_THEME, AI_PDF }
    record RowError(int row, String message) {}
    record Preview(UUID proposalId, Source source, String reference, List<Question> questions, List<RowError> errors) {}
    record Approval(@NotNull UUID quizId, @NotNull @Size(min = 1, max = 100)
                    List<@NotNull @Valid Question> questions) {}

    private final EntityManager data;
    private final Quizzes quizzes;
    private final Validator validator;

    Proposals(EntityManager data, Quizzes quizzes, Validator validator) {
        this.data = data;
        this.quizzes = quizzes;
        this.validator = validator;
    }

    Preview preview(UUID owner, Source source, String reference, List<Question> questions, List<RowError> errors) {
        if (!errors.isEmpty()) return new Preview(null, source, reference, questions, errors);
        var proposal = new Proposal(owner, source, reference, questions.size());
        data.persist(proposal);
        return new Preview(proposal.id, source, reference, questions, List.of());
    }

    Quizzes.Draft approve(UUID owner, UUID proposalId, Approval input) {
        var proposal = data.find(Proposal.class, proposalId, LockModeType.PESSIMISTIC_WRITE);
        if (proposal == null || !proposal.ownerId.equals(owner) || !Instant.now().isBefore(proposal.expiresAt)) throw missing();
        if (proposal.approvedAt != null) throw conflict("Cette proposition a déjà été validée.");
        if (input.questions().size() > proposal.questionCount) throw invalid("Le nombre de questions validées dépasse la proposition.");
        input.questions().forEach(this::validate);
        var draft = quizzes.appendQuestions(owner, input.quizId(), input.questions());
        proposal.approvedAt = Instant.now();
        proposal.quizId = input.quizId();
        return draft;
    }

    void validate(Question question) {
        var errors = validator.validate(question);
        if (!errors.isEmpty()) {
            var error = errors.iterator().next();
            throw invalid(error.getPropertyPath() + " " + error.getMessage());
        }
        question.validatePublication();
    }

    @Scheduled(fixedDelay = 3600000)
    public void forgetExpired() {
        data.createQuery("delete from Proposal p where p.approvedAt is null and p.expiresAt <= :now")
                .setParameter("now", Instant.now()).executeUpdate();
    }
}
