package com.candor.backup;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneOffset;

import com.candor.common.ApiException;
import com.candor.ratelimit.RateLimited;
import com.candor.ratelimit.RateLimited.LimitKind;
import com.candor.security.AuthenticatedUser;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/backup")
class BackupController {

    private final BackupService backups;

    BackupController(BackupService backups) {
        this.backups = backups;
    }

    @GetMapping("/export")
    @RateLimited(LimitKind.UPLOAD)
    ResponseEntity<BackupDocument> export(@AuthenticationPrincipal AuthenticatedUser user) {
        String filename = "candor-backup-" + LocalDate.now(ZoneOffset.UTC) + ".json";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(backups.export(user.id()));
    }

    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RateLimited(LimitKind.UPLOAD)
    BackupService.ImportSummary importBackup(@AuthenticationPrincipal AuthenticatedUser user,
                                             @RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw ApiException.badRequest("no_file", "Choose a backup file to restore.");
        }
        return backups.importFile(user.id(), file.getBytes());
    }
}
