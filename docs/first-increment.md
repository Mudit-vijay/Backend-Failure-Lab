# Follow the first increment

Example input:

```bash
java -jar worker/target/bfl-worker.jar run --source labs/hello-java/v1/starter/Main.java
```

1. **WorkerMain** recognizes exactly `run --source PATH`. Bad arguments return exit 2 before Docker is called. It loads trusted environment settings through WorkerConfig.
2. **JavaLabRunner.readSource** reads at most 65,537 bytes, allowing it to reject anything above the 65,536-byte contract. It rejects symlinks, other filenames, malformed UTF-8, blank source and NUL characters. It keeps the exact bytes rather than silently editing them.
3. **JavaLabRunner.run** requires Linux and a non-root UID/GID. It validates a private state directory and takes a file lock. Another process sharing that directory cannot run at the same time. An existing quarantine marker stops execution.
4. **DockerClient** confirms the approved image exists locally. A missing image is an infrastructure error, not permission to download an arbitrary replacement.
5. **JavaLabRunner.execute** generates an attempt UUID and creates a private temporary workspace. Main.java is copied there, so changes to the original after submission do not change this execution's snapshot.
6. **DockerClient.create** builds a fixed list of Docker arguments. No learner text is inserted into a shell command. The container sees only the read-only workspace and its temporary filesystem; it has no network or Docker socket.
7. **ProcessRunner** starts each CLI command and reads stdout/stderr concurrently using Java 21 virtual threads. Reading both prevents a full pipe from freezing execution. A shared budget bounds stored output; a deadline bounds process time.
8. The worker executes fixed `javac` arguments. Compiler errors produce COMPILATION_FAILED. A successful compilation permits the fixed `java` command. Timeout, nonzero exit, and output overflow stay distinct.
9. **assess** compares the actual stdout to the published expected output. Only an exact match passes this smoke lab; a printed PASSED marker has no special meaning.
10. The `finally` block inspects the generated name and verifies its attempt label before deleting the exact container ID. It queries again to confirm removal, then removes the private source/workspace. If local cleanup is uncertain, the result cannot be a pass and the worker is quarantined.
11. **WorkerMain** displays the attempt, source digest, outcome, cleanup and bounded diagnostics. The CLI exit code is useful for scripts. No queue or frontend is involved yet.

Java `finally` runs during ordinary exceptions, not after every OS-level crash or forced process kill. The newer durable-state increment now records intent before resources and reconciles unfinished attempts on restart; see [worker recovery](worker-recovery.md). The lifecycle walkthrough above describes the original foundation and should be read with that extension. Tests with a mocked process do not prove Docker integration; the optional live gate runs actual compilation/execution fixtures.
