package com.quiz.identity;

import com.quiz.identity.PasskeyService.Passkey;
import com.quiz.identity.StudentAdminService.StudentAccountStatus;
import com.quiz.identity.StudentDirectoryRepository.ClassRef;
import com.quiz.identity.StudentDirectoryRepository.HistoryEntry;
import com.quiz.identity.StudentDirectoryRepository.QuizResult;
import com.quiz.identity.StudentDirectoryRepository.RecentCheckIn;

import java.math.BigDecimal;
import java.util.List;

/** B44: everything about one student for the admin's detail page (api/openapi.yaml StudentDetail). No ref ID. */
public record StudentDetail(StudentAccountStatus account, List<ClassRef> classes, List<Passkey> devices,
                            int notificationDevices, List<CourseAttendance> attendance,
                            List<RecentCheckIn> recentCheckIns, List<QuizResult> quizResults,
                            List<HistoryEntry> history) {

    /** Attendance on one course: excused lectures are left out of {@code percent}, null when none count. */
    public record CourseAttendance(String courseId, String courseCode, String courseTitle, int held, int attended,
                                   int excused, BigDecimal percent) {
    }
}
