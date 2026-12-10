# Flow

## Overview

Contains the components that form an integration flow.

## Configuration options

| Property | Meaning |
| --- | --- |
| `flowStartupType` | AUTOMATIC starts the flow on activation; MANUAL waits for an operator; DISABLED prevents start. Persisted runtime controls can take precedence. Preserve operator choices. |

## Detailed configuration

### flowStartupType

Controls this flow on module activation: AUTOMATIC starts it, MANUAL waits for an explicit operator start, and DISABLED prevents starting it. Use Studio or the module-local Blue Console and supported runtime controls to manage flows.

Studio generates a per-flow ikasan.module.activator.startup.type.flowStartupTypes[index]=Flow Name,AUTOMATIC entry; the module property sets defaultStartupType separately. Through AI proposals use setFlowProperty with property flowStartupType.

**DEMO ACCEPTANCE RULE: DO NOT LEAVE DEMO FLOWS STOPPED. While the module is running, every requested normal demo flow must remain running and ready. A stopped flow does no work; quietly disabling it hides missing setup and makes developers waste time tracing why nothing happens. A visible startup error exposes the fault, but is still incomplete. Fix the cause and verify delivery and continued readiness, or report BLOCKED/INCOMPLETE with the exact remaining action. A README explanation or successful build does not make a stopped demo complete.**

Keep normal ESB flows AUTOMATIC. Missing services or configuration are blockers to resolve, not reasons to set MANUAL or DISABLED and hide startup failures. Report the prerequisites and verify delivery after setup is resolved. Do not invent credentials or destinations. Use MANUAL or DISABLED only when the developer explicitly requests it; preserve existing operator choices.

Persisted database startup controls can take precedence over new properties. Check the effective runtime setting; allowDbOverwrite defaults to false. Do not globally enable overwrite or erase operator settings just to make a demo pass. MANUAL does not bypass Spring bean creation or validate missing implementations.

## Runtime behaviour

A flow is a long-lived integration service. Running without new input is normal. Start and stop it with the module-local Blue Console; the Ikasan Dashboard is a separate central administration product. Verify the effective startup policy rather than assuming a changed generated property overrides persisted runtime configuration.
