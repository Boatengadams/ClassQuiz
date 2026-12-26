package com.quiz.attendance;

import com.quiz.attendance.AttendanceDtos.LectureLive;
import com.quiz.quiz.PlayEvents;
import com.quiz.quiz.PlayService;
import com.quiz.quiz.RunRepository;
import com.quiz.attendance.LectureQuizzes;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StreamShutdownTest {

    @Test
    void closeAllCompletesEveryLectureAndPlayWatcher() throws Exception {
        LectureSessionService sessions = mock(LectureSessionService.class);
        AttendanceRepository attendance = mock(AttendanceRepository.class);
        LectureQuizzes quizzes = mock(LectureQuizzes.class);
        LectureLiveService lectureLive = new LectureLiveService(sessions, attendance, quizzes);
        when(sessions.view(1)).thenReturn(new com.quiz.attendance.AttendanceDtos.LectureSession(
                "1", "2", "BS", "Business", "3", "Hall", null, null, null, "123456", null, null,
                Instant.now().toString(), Instant.now().plusSeconds(600).toString(), "open", 0, 0, 0));
        when(attendance.refused(1)).thenReturn(0);
        when(attendance.flagged(1, 100)).thenReturn(List.of());
        when(quizzes.live(null)).thenReturn(null);
        SseEmitter lectureOne = lectureLive.watch(1);
        SseEmitter lectureTwo = lectureLive.watch(1);

        RunRepository runs = mock(RunRepository.class);
        PlayService play = mock(PlayService.class);
        PlayEvents playEvents = new PlayEvents(runs, play, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        RunRepository.Run run = new RunRepository.Run(2, 3, 4, 5, "Quiz", "QZ", false,
                false, 1, 1, Instant.EPOCH, null, false);
        SseEmitter playOne = (SseEmitter) invoke(playEvents, "watch", new Class<?>[]{RunRepository.Run.class, long.class}, run, 10L);
        SseEmitter playTwo = (SseEmitter) invoke(playEvents, "watch", new Class<?>[]{RunRepository.Run.class, long.class}, run, 11L);
        lectureLive.closeAll();
        invoke(playEvents, "closeAll", new Class<?>[]{});

        assertThat(lectureLive.watcherCount()).isZero();
        assertThat(invoke(playEvents, "watcherCount", new Class<?>[]{})).isEqualTo(0);
        for (SseEmitter emitter : List.of(lectureOne, lectureTwo, playOne, playTwo)) {
            var complete = org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.class
                    .getDeclaredField("complete");
            complete.setAccessible(true);
            assertThat(complete.getBoolean(emitter)).isTrue();
        }
    }

    private static Object invoke(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(target, args);
    }
}
