package io.github.muditvijay.bfl.middleware;

import java.net.URI;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class JobController {
    private final JobService jobs;
    private final LabCatalog catalog;
    public JobController(JobService jobs, LabCatalog catalog) { this.jobs = jobs; this.catalog = catalog; }

    @PostMapping(value = ApiRoutes.JOBS, consumes = "application/json", produces = "application/json")
    public ResponseEntity<JobView> submit(Principal principal, @RequestHeader("Idempotency-Key") UUID key,
                                         @RequestBody Submission submission) {
        var accepted = jobs.submit(UUID.fromString(principal.getName()), key, submission);
        return ResponseEntity.status(accepted.created() ? 201 : 200)
                .location(URI.create(ApiRoutes.JOBS + "/" + accepted.job().id()))
                .header("Cache-Control", "no-store").body(accepted.job());
    }

    @GetMapping(ApiRoutes.JOB)
    public ResponseEntity<JobView> get(Principal principal, @PathVariable UUID id) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(jobs.get(UUID.fromString(principal.getName()), id));
    }

    @GetMapping(ApiRoutes.LABS)
    public Object labs() { return jobs.labs(); }

    @GetMapping(ApiRoutes.LAB)
    public ResponseEntity<LabCatalog.PublicLab> lab(@PathVariable String id) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(catalog.get(id));
    }
}
