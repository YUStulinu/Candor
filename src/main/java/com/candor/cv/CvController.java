package com.candor.cv;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import com.candor.common.ApiException;
import com.candor.ratelimit.RateLimited;
import com.candor.ratelimit.RateLimited.LimitKind;
import com.candor.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/cvs")
class CvController {

    private final CvService cvs;

    CvController(CvService cvs) {
        this.cvs = cvs;
    }

    record CvPatch(
            @Size(max = 80, message = "A CV name can be at most 80 characters.") String label,
            Boolean isDefault,
            @Size(max = 60_000, message = "The CV text can be at most 60,000 characters.") String text) {
    }

    @GetMapping
    List<CvSummary> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return cvs.list(user.id());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RateLimited(LimitKind.UPLOAD)
    ResponseEntity<CvSummary> upload(@AuthenticationPrincipal AuthenticatedUser user,
                                     @RequestParam("file") MultipartFile file,
                                     @RequestParam(value = "label", required = false) String label) throws IOException {
        if (file.isEmpty()) {
            throw ApiException.badRequest("no_file", "Choose a CV file to upload.");
        }
        CvSummary cv = cvs.upload(user.id(), file.getBytes(), file.getOriginalFilename(), label);
        return ResponseEntity.status(HttpStatus.CREATED).body(cv);
    }

    @GetMapping("/{id}")
    CvDetail get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return cvs.get(user.id(), id);
    }

    @PatchMapping("/{id}")
    CvSummary update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                     @Valid @RequestBody CvPatch body) {
        return cvs.update(user.id(), id, new CvService.CvUpdate(body.label(), body.isDefault(), body.text()));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        cvs.delete(user.id(), id);
        return ResponseEntity.noContent().build();
    }
}
