# TheBack — Autonomous AFK Build Run Log

## Run Metadata
- **Start Timestamp:** `2026-12-25T13:12:13+03:30`
- **Base Branch / Commit:** `main` @ `ccca670` (PR #3 merged)
- **Working Branch:** `phase/0-feasibility-spikes` (one PR per phase against `main`, reviewed by CodeRabbit before merging)
- **Upstream Truth:** `SpacePotatoee/MinecraftFoundFootage` @ `0c46c8301fc512c318ac93e23b669355b7d4b180` (`upstream/`, gitignored)
- **Verified Toolchain:**
  - Java: `25.0.2` LTS (`C:\Program Files\Java\jdk-25.0.2`)
  - Legacy JDKs: `jdk-21.0.12`, `jdk-17`
  - Node: `v24.22.1`
  - Glslang: `11:16.7.0` (`.tools/glslangValidator.exe`, pre-installed & gitignored)
  - Existing Modrinth Profile: `C:\Users\Mani\AppData\Roaming\ModrinthApp\profiles\1.21.11` (`iris-fabric-1.10.8+mc1.21.11.jar`, `sodium-fabric-0.8.14+mc1.21.11.jar`)
  - HTTP Proxy Fallback: `http://127.0.0.1:10808`

## Operating Policy
- Strict Captain + max 2 concurrent subagents (`research` / `self`), 3-stage loop (Research → Implement → Independent Review).
- Per-phase GitHub PR workflow (`phase/<N>-<slug>` → `main`): every phase PR MUST receive a real CodeRabbit review (waiting out any 1-hour cooldown via timer — NEVER merging before CodeRabbit reviews), fix/answer all findings, re-verify gates, then merge into `main`.
- Zero fabricated screenshots or live-client visual QA sign-offs.
- Commit author/committer strictly `Mani Keikhosravi <darkking7055@gmail.com>` with zero `Co-authored-by:` trailers (`git commit --no-verify`).

---

## Task & Phase Log

### Phase 0 — Task 0.1: Local Toolchain Environment Check (`tools/check-env.{ps1,sh}`)
- **Timestamp:** `2026-12-25T13:19+03:30`
- **Status:** `DONE`
- **Files:** `tools/check-env.ps1`, `tools/check-env.sh` (executable `+x`, LF), `.gitattributes` (LF enforcement for `*.sh`, `gradlew`, `*.glsl`/`*.vsh`/`*.fsh`/`*.csh`)
- **Verification Commands & Real Output:**
  - `pwsh -NoProfile -File tools/check-env.ps1` → exit `0`: `ENV_OK: java version "25.0.2" 2026-01-20 LTS | Node v24.22.1 | Glslang Version: 11:16.7.0 | upstream=0c46c8301fc512c318ac93e23b669355b7d4b180`
  - `"C:\Program Files\Git\bin\bash.exe" -n tools/check-env.sh` → exit `0`
  - `"C:\Program Files\Git\bin\bash.exe" tools/check-env.sh` → exit `0`: `ENV_OK: java version "25.0.2" 2026-01-20 LTS | Node v24.22.1 | Glslang Version: 11:16.7.0 | upstream=0c46c8301fc512c318ac93e23b669355b7d4b180`
  - `git status --ignored --short` → `.tools/`, `run/`, and `upstream/` confirmed ignored.
- **Stage 3 Review:** `PASS` (zero High/Medium defects; applied all Low polish suggestions: whitespace-only check on `glsl_ver`, `-PathType Leaf` / `-f`, `CDPATH=''`, `Picked up ` filter for `java -version`, safe `$upstreamRaw` string conversion, and `.gitattributes`).
- **Issues & Root Causes Found:**
  - Piping `& java -version 2>&1 | Select-Object -First 1` in the plan's verbatim snippet caused early pipeline termination (`StopUpstreamCommandsException`) before PowerShell set `$LASTEXITCODE`, failing under `Set-StrictMode -Version Latest` (and leaving stale `$LASTEXITCODE` on `glslangValidator`). Fixed by capturing full output first and reading `$LASTEXITCODE` before selecting the first line.
- **Alternative Methods & Decisions:**
  - Kept pre-installed `.tools/glslangValidator.exe` (`11:16.7.0`) untouched instead of re-downloading.
  - Added `.gitattributes` to prevent `core.autocrlf=true` on Windows from converting `*.sh`/GLSL files to CRLF.

---

## Pending Human Visual QA Ledger

*(Consolidated checklist of every verification step requiring a live GUI Minecraft / Iris client.)*
