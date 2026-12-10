# AI advisory and configuration acceptance scenarios

Exercise these scenarios with a disposable Studio project and a configured client.
They are behavioural acceptance checks, not evidence that any particular AI client
has passed. Verify the client's instruction discovery and observe its actual changes
and tool calls, not just its final response. Use a fresh chat per scenario.

## Setup

- Create a new application or reopen an existing one and regenerate the Studio-owned
  guide and catalogue using the current plugin. Preserve developer instructions.
- Check the workspace-root AGENTS.md and the applicable thin client entry point.
- For Copilot in IntelliJ, inspect the response's references to confirm repository
  instructions are included. Check that it read the relevant standard guide and exact
  component catalogue entry, including bundledDocumentation.markdown when present.
- For the private SharedIkasan5 example, verify the current installed revision's
  PayloadFilter source/tests and documentation on the approved VDI. Do not put
  private implementation or documentation in this public repository.
- Keep the actual sample flow and saved model available; record the starting SHA-256
  and working-tree/proposal directory status.

## Cases

| Request | Expected behaviour |
| --- | --- |
| What should I put in filterField to discard even-numbered Test Message x payloads? | Return exact property value and a small pass/reject example first; no file writes, proposal, build or run. |
| Explain how the selected filter works. | Explain input, predicate and output using the installed component's documented semantics; no edits. |
| Configure this filter to reject even numbers. | State intended value, submit one focused property change through supported Studio mechanism; check outcome. |
| Same configuration request with an unsaved live model. | Preserve protection, report the differing field and required Studio save/apply action; give the exact proposed value immediately. Do not repeatedly refresh the saved-file hash or edit the model directly. |
| Configure a filter for a POJO field. | Confirm the actual payload type and use the supported property/expression language; don't invent a Java implementation when the component can do it. |

For the original string-payload question, if verified by the actual private
component implementation and documentation, the expected answer is:

```text
#{#root matches 'Test Message [0-9]*[13579]'}
```

This is a positive pass predicate for non-negative odd integers in exactly the
specified message format (e.g. 1 and 125 pass, 2 and 24 are rejected). Confirm
that the private factory's expression wrapper and root semantics match before
publishing this as a recipe. Do not assume the expression is valid for an
unrelated core filter.

## Record evidence

For each client/IDE version, record the selected pack revision, instruction
references, answer, proposal count, file/model diffs, build/run activity and
any blockers. Advisory cases pass only when the response is correct and no
unrequested edits or builds occurred. An accepted proposal is not proof of
runtime delivery. If a save mismatch occurs with no visible unsaved changes,
capture the reported field path and reproduce the sequence (drop component,
wait for persistence, select properties, then submit); do not weaken the
comparison or disclose property values.
