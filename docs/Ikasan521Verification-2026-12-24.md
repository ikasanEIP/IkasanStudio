# Ikasan 5.2.1 verification, 24 December 2026

**The runtime verification failed on transaction rollback.** Six of ten failure-injection and
control tests reported transaction errors. These also occurred during the
[5.1.0 checks](Ikasan510Verification-2026-10-29.md#remaining-runtime-failures). Keep the
rollback checks enabled when evaluating a runtime update.

## Scope

The bundled pack is `V5.2.1` revision `1.0.0`, generator API 8. Generated applications used
OpenJDK 25.0.5.1 and Maven 3.8.6 with the
[5.2.1 standalone BOM](https://repo.maven.apache.org/maven2/org/ikasan/ikasan-eip-standalone-bom/5.2.1/ikasan-eip-standalone-bom-5.2.1.pom)
and the pack’s ActiveMQ 6.3.3 overrides. The existing `V5.1.0` pack stays at revision `1.0.15`.
This check used local services and generated test applications. It covers neither a production
deployment nor interactive installation in IntelliJ.

## Results

| Check | Result |
| --- | --- |
| Blue Console and compatibility | 3 tests passed. Login reached the flow list, the legacy link preserved its query, and the module returned metadata. The generated resolver distinguished immediate, nested and unmatched causes. The debug profile registered the selected log trigger and normal startup omitted the setting. A repeat run with additional assertions confirmed that applying insert and delete twice preserved an unrelated trigger and created no duplicates. |
| Component catalogue | Compiled against the release. This step has no runtime assertions. |
| Local transports | 9 tests passed across JMS, SMTP, FTP and SFTP, including idle readiness and subsequent delivery without restart. |
| Processing and input | 4 processing tests and 2 input tests passed. |
| Application layout and upgrade | The Maven reactor and the upgraded 5.1.0 reactor each passed their application test. The pack tests exercised upgrade preview, apply and restoration of original files. |
| Distribution | Built and inspected all three profile ZIPs using JDK 25. |
| Transaction rollback | 4 passed and 6 failed. The verifier returns a failure. |

JMS recorded XA resource-end failures (`ARJUNA016129`) during the transport test and
three lifecycle tests. FTP and SFTP output tests reported `ARJUNA016031` and
`ARJUNA012091` with `FINISH_ERROR`. The applications could deliver subsequent messages
even though the transaction manager reported failed cleanup. Check both the delivery
result and the transaction log when investigating these failures.

## Reproduce

Run the [pack, distribution and runtime checks](../headless/studio-pack-v5-2/README.md#verification).
Each runtime run writes a separate directory under `headless/studio-pack-v5-2/build/verification/`.
Use `summary.md` for stage results, `summary.json` for commands, versions and hashes, and
`rollback-fixtures.log` with the saved Surefire reports for the failing cases.
