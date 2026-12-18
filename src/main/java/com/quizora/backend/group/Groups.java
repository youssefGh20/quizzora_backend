package com.quizora.backend.group;

import static com.quizora.backend.common.ApiErrors.*;
import java.util.List;
import java.util.UUID;

import com.quizora.backend.account.Accounts;
import com.quizora.backend.quiz.Quizzes;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class Groups {
    public record Name(@NotBlank @Size(max = 100) String name) {}
    public record Member(@NotBlank @Email @Size(max = 254) String email) {}
    public record Assign(@NotNull UUID quizId) {}
    public record Task(UUID id, UUID groupId, UUID quizId, String title) {}
    public record View(UUID id, String name, List<Accounts.Profile> members, List<Task> assignments) {}

    private final EntityManager data;
    private final Accounts accounts;
    private final Quizzes quizzes;

    public Groups(EntityManager data, Accounts accounts, Quizzes quizzes) {
        this.data = data;
        this.accounts = accounts;
        this.quizzes = quizzes;
    }

    public View create(UUID teacher, Name input) {
        var group = new StudyGroup(teacher, input.name().strip());
        data.persist(group);
        return view(group);
    }

    @Transactional(readOnly = true)
    public List<View> owned(UUID teacher) {
        return data.createQuery("from StudyGroup g where g.teacherId = :teacher order by g.name, g.id", StudyGroup.class)
                .setParameter("teacher", teacher).getResultList().stream().map(this::view).toList();
    }

    public View addMember(UUID teacher, UUID id, Member member) {
        StudyGroup group = own(teacher, id, LockModeType.PESSIMISTIC_WRITE);
        group.members.add(accounts.findEmail(member.email()).id());
        return view(group);
    }

    public View assign(UUID teacher, UUID id, Assign input) {
        StudyGroup group = own(teacher, id, LockModeType.PESSIMISTIC_WRITE);
        var version = quizzes.ownedPublication(input.quizId(), teacher);
        if (assignments(id).stream().noneMatch(a -> a.versionId.equals(version.id()))) {
            data.persist(new Assignment(id, version.id()));
        }
        return view(group);
    }

    @Transactional(readOnly = true)
    public List<Task> assignedTo(UUID member) {
        return data.createQuery("""
                select a from Assignment a join StudyGroup g on g.id = a.groupId
                where :member member of g.members order by g.name, a.id
                """, Assignment.class).setParameter("member", member).getResultList().stream().map(this::task).toList();
    }

    @Transactional(readOnly = true)
    public Quizzes.Version versionFor(UUID assignmentId, UUID member) {
        Assignment assignment = data.find(Assignment.class, assignmentId);
        if (assignment == null || !data.find(StudyGroup.class, assignment.groupId).members.contains(member)) throw missing();
        return quizzes.byId(assignment.versionId);
    }

    @Transactional(readOnly = true)
    public List<UUID> assignmentIds(UUID teacher, UUID groupId) {
        own(teacher, groupId, LockModeType.NONE);
        return assignments(groupId).stream().map(a -> a.id).toList();
    }

    private StudyGroup own(UUID teacher, UUID id, LockModeType lock) {
        StudyGroup group = data.find(StudyGroup.class, id, lock);
        if (group == null || !teacher.equals(group.teacherId)) throw missing();
        return group;
    }

    private List<Assignment> assignments(UUID group) {
        return data.createQuery("from Assignment a where a.groupId = :group order by a.id", Assignment.class)
                .setParameter("group", group).getResultList();
    }

    private View view(StudyGroup group) {
        return new View(group.id, group.name, group.members.stream().map(accounts::get)
                .sorted(java.util.Comparator.comparing(Accounts.Profile::name)).toList(),
                assignments(group.id).stream().map(this::task).toList());
    }

    private Task task(Assignment assignment) {
        var version = quizzes.byId(assignment.versionId);
        return new Task(assignment.id, assignment.groupId, version.quizId(), version.content().title());
    }
}
