# Lab authoring conventions

- Read the selected lab's README, base, lab.yaml, SDK and assessment before changing its contract. See [YAML configuration](../docs/lab-configuration.md).
- Choose editable existing Java business-logic paths based on what solving the exercise requires. Keep build configuration, dependency set, launch scripts and grading under platform control. Do not broaden editing to unrelated files or arbitrary project uploads.
- Preserve published lab identity: changes to base, editing policy or assessment requirements need an explicit version/compatibility decision. Do not silently regenerate expected hashes or rewrite a released policy to make a fixture pass.
- The manifest configures an implemented profile; adding an assessment name does not supply its grader. Keep SDK labels/approved image, base fingerprint, configuration identity and expected APIs consistent.
- Assess observable behavior rather than matching the reference implementation. Maintain broken, correct and meaningfully incomplete examples. Expose diagnostic failures without allowing submitted stdout or editable tests to award a pass.
- Trusted probes must have bounded responses, deadlines and complete observation validation. Preserve separation from learner filesystem/process control and the existing restricted network channel; do not publish ports or enable internet access casually.
- Do not confuse worker restart recovery with durability of the application's own in-memory state. State precisely whether the lab covers one instance, persistence, concurrent requests or multiple replicas.
- SDK builds are explicit operator setup and may download fixed dependencies. Runtime assessments stay offline. Honor build-only/test deferral and do not rebuild an image merely because source documentation changed.
- Use temporary isolated fixtures and never real learner database credentials. Future hosted PostgreSQL labs need explicit migration/role/schema, destination and remote-cleanup contracts before being called supported.
