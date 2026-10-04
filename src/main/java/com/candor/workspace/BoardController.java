package com.candor.workspace;

import java.util.List;

import com.candor.cv.CvService;
import com.candor.cv.CvSummary;
import com.candor.security.AuthenticatedUser;
import com.candor.task.AiTaskService;
import com.candor.task.AiTaskView;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Everything the board needs on page load, in one request (and one transaction). */
@RestController
class BoardController {

    private final BoardQueries queries;
    private final CvService cvs;
    private final AiTaskService tasks;

    BoardController(BoardQueries queries, CvService cvs, AiTaskService tasks) {
        this.queries = queries;
        this.cvs = cvs;
        this.tasks = tasks;
    }

    record BoardView(boolean ai, List<JobSummary> jobs, List<CvSummary> cvs, List<AiTaskView> activeTasks,
                     BoardQueries.Funnel funnel) {
    }

    @GetMapping("/api/board")
    @Transactional(readOnly = true)
    public BoardView board(@AuthenticationPrincipal AuthenticatedUser user) {
        return new BoardView(
                tasks.aiEnabled(),
                queries.jobSummaries(user.id()),
                cvs.list(user.id()),
                tasks.active(user.id()),
                queries.funnel(user.id()));
    }
}
