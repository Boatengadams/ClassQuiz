package com.quiz.reporting;

import com.quiz.reporting.ReportRepository.Participant;
import com.quiz.reporting.ReportRepository.QuestionInfo;
import com.quiz.reporting.ReportRepository.Served;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The quiz report counts only what each student was served. */
class QuizReportBuilderTest {

    @Test
    void figuresComeFromServedQuestionsOnly() {
        List<QuestionInfo> questions = List.of(new QuestionInfo(100, 1, 1, "Costs", "Q100", "A"),
                new QuestionInfo(101, 1, 2, "Costs", "Q101", "B"), new QuestionInfo(200, 2, 1, null, "Q200", "C"));
        List<Served> served = List.of(
                // student 1: served 100 and 200, both right
                new Served(1, 100, 1, true, "A", true, 4000), new Served(1, 200, 2, true, "C", true, 6000),
                // student 2: served 101 (wrong) and 200 (timed out)
                new Served(2, 101, 1, true, "D", false, 9000), new Served(2, 200, 2, true, null, false, 20000),
                // student 3: served 100 but never answered (not a participant)
                new Served(3, 100, 1, false, null, false, 0));
        List<Participant> participants = List.of(new Participant(1, "Ama Mensah", "I1"),
                new Participant(2, null, "I2"));

        QuizReportBuilder.Figures f = QuizReportBuilder.build(served, questions, participants);

        assertThat(f.participants()).isEqualTo(2);
        assertThat(f.averageAccuracy()).isEqualTo(0.4); // 2 correct of 5 served
        assertThat(f.averageTimeMs()).isEqualTo(6333); // answered (not timed out): 4000, 6000, 9000
        assertThat(f.ranking()).extracting(r -> r.rank() + " " + r.displayName() + " " + r.correct() + "/" + r.total()
                + " " + r.indexNumber()).containsExactly("1 Ama Mensah 2/2 I1", "2 I2 0/2 I2");

        var q100 = f.questions().get(0);
        assertThat(q100.served()).isEqualTo(2);
        assertThat(q100.answered()).isEqualTo(1);
        assertThat(q100.correctShare()).isEqualTo(0.5);
        assertThat(q100.optionCounts().A()).isEqualTo(1);
        var q200 = f.questions().get(2);
        assertThat(q200.timedOut()).isEqualTo(1);
        assertThat(q200.answered()).isEqualTo(1);
        assertThat(q200.avgTimeMs()).isEqualTo(6000);
        assertThat(f.questions().get(1).optionCounts().D()).isEqualTo(1);

        assertThat(f.topics()).extracting(t -> t.topic() + "=" + t.accuracy())
                .containsExactly("Costs=0.3333", "No topic=0.5");
        assertThat(f.laps()).extracting(l -> l.lap() + "=" + l.accuracy()).containsExactly("1=0.3333", "2=0.5");
    }

    @Test
    void tiesShareARankAndAnEmptyRunIsZero() {
        List<Served> served = List.of(new Served(1, 100, 1, true, "A", true, 5000),
                new Served(2, 100, 1, true, "A", true, 5000), new Served(3, 100, 1, true, "B", false, 1000));
        var ranking = QuizReportBuilder.ranking(served, List.of(new Participant(1, "A", "1"),
                new Participant(2, "B", "2"), new Participant(3, "C", "3")));
        assertThat(ranking).extracting(r -> r.rank()).containsExactly(1, 1, 3);

        QuizReportBuilder.Figures empty = QuizReportBuilder.build(List.of(), List.of(), List.of());
        assertThat(empty.averageAccuracy()).isZero();
        assertThat(empty.averageTimeMs()).isNull();
    }
}
