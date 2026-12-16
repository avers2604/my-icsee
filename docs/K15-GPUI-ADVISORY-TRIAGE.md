# K15.3.4 — exact Android GPUI findings and dependency routes (2026-12-16)

Parent 09040b914020200dee937a4868a168647f6804cb. Android validation 49655340824 passed. GPUI audit 49655340810 passed as an evidence-generation job, not build approval. Its report artifact 16933467475 records five OSV matches, all confirmed INFO Unmaintained advisories in RustSec:
- chrono 0.4.46 — RUSTSEC-2026-0543; evaluate jiff or time.
- instant 0.1.13 — RUSTSEC-2024-0384; evaluate web-time or std::time where appropriate.
- paste 1.0.15 — RUSTSEC-2024-0436; evaluate pastey or upstream macro replacement.
- rustybuzz 0.20.1 — RUSTSEC-2026-0206; evaluate harfrust.
- ttf-parser 0.25.1 — RUSTSEC-2026-0192; evaluate skrifa.

All five advisories list no patched version. These are maintenance findings, not five demonstrated exploitable vulnerabilities. No severity downgrade or exception; build_authorized remains false. Alternatives are research candidates, not drop-in or verified replacements. Sources: https://rustsec.org/advisories/RUSTSEC-2026-0543.html , https://rustsec.org/advisories/RUSTSEC-2024-0384.html , https://rustsec.org/advisories/RUSTSEC-2024-0436.html , https://rustsec.org/advisories/RUSTSEC-2026-0206.html , https://rustsec.org/advisories/RUSTSEC-2026-0192.html .

Add deterministic shortest dependency path and reachable direct parents for every exact registry name/version or Git commit advisory. Operate on the already digest-verified archive metadata; fail on unknown or unreachable findings, missing graph root/edges. The paths are from conservative Cargo metadata, not proof of actual compiled or runtime dependencies; do not infer device exposure. No source download or build step added. Local RED missing module; GREEN four Python unit tests, including cycle, multiple parents, exact version, git, missing edge and unreachable finding. Source blob 1ccf3159f6203d721967660b715892b6d41e8363, test 21d9c6cf91251d39937fd5c117f7ec19bf9de1dd. Actual exact archive + network OSV integration requires CI. Next review upstream parents and alternative graph, preserve accepted lock and independently review provenance and licenses before any Android cross-compilation. Keep Compose and Android API30. No APK, no GPUI in production, no Windows/Linux target, no dependency upgrade or main branch changes.
