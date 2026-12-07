---
name: bfl-code-explanation
description: Explain BFL commands, Java classes and execution/system-design flows from first principles with concrete inputs and failure paths. Use for learning and walkthrough requests; explanation alone does not authorize implementation or application execution.
---

# Explain BFL code

Read the actual selected file and the small number of callees needed to trace behavior. The learner wants important responsibilities and design decisions, not memorization of every line. Do not infer familiarity with command-line arguments, Java syntax, processes, pipes, locks, containers or network namespaces.

Start with what problem the file solves and where it runs. Introduce unfamiliar terms before using them. For a CLI example, separate Java launcher arguments from application args, show zero-based positions and distinguish parsing from file access or execution.

Follow one concrete input through the actual methods: parameter values, variables, conditionals, callees, side effects, returned data, printed output and exit/failure behavior. Explain syntax only where it helps that trace. Show one relevant failure path and why the chosen design handles it; compare an alternative by when it would fit.

Distinguish worker process, learner application, probe, container and local state folder. A lock is ownership, not a boolean file-existence check. A hash checks identity against trusted expectations; a printed pass marker or zero subprocess exit is not assessment. A report record/display is not durable persistence or remote delivery unless the code performs it.

Use a compact flow diagram or table only when it clarifies relationships. When explaining the whole project, group current classes by the execution flow and label planned services as planned. Prefer links to actual files over invented class names.

An explanation request is read-only by default. Do not start containers, rebuild SDKs, alter source or run the example unless asked. If a real defect is discovered, explain the finding and separate proposed correction from implemented behavior.
