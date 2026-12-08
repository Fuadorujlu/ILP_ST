# CI pipeline evidence

**Purpose.** Shows that each CI gate passes good code and stops bad code, with the real GitHub runs, and how to make every gate fail on purpose.

The pipeline is `.github/workflows/ci.yml`. The thresholds are in `template/pom.xml` and `template/perf-baseline.properties`.

## 1. Runs on GitHub

| What it shows | Run or PR | Result |
|---|---|---|
| Perf gate stops main when the baseline file is missing | [Run 48008133563](https://github.com/Fuadorujlu/ILP_ST/actions/runs/48008133563) on `a6ee6f4` | fast passed (110 tests, 0 failures, coverage met, SpotBugs 0 High). slow tests passed with p95 3.64 ms, then the perf step failed with limit 0.00 ms |
| A deliberately broken test fails fast | [Run 48010958992](https://github.com/Fuadorujlu/ILP_ST/actions/runs/48010958992) on `demo-broken-test` | `allUnratedTotalIsZero` failed (expected 1.00), 110 tests, 1 failure. slow did not start |
| The failing PR cannot be merged | https://github.com/Fuadorujlu/ILP_ST/pull/1 | fast red, merge blocked by branch protection |

## 2. Screenshots

**1. Perf gate failing on a missing baseline.** ![Perf gate failure](ci-evidence/1-perf-gate-missing-baseline.png)
The perf step stops the build when it has no baseline, so a broken gate cannot pass silently.

**2. Branch protection rule.** ![Branch protection rule](ci-evidence/2-branch-protection-rule.png)
`main` needs a pull request and a passing `fast` check before anything can merge.

**3. Pull request blocked.** ![Blocked pull request](ci-evidence/3-pr-blocked.png)
The demo PR from `demo-broken-test` breaks one assertion on purpose. `fast` goes red and GitHub blocks the merge. The PR stays open and is never merged.

## 3. Every gate and its status

| Gate (job) | Deliberate change | Expected result | Status |
|---|---|---|---|
| Fast tests (fast) | Break an enabled assertion | fast red, slow does not start | Shown on GitHub, run 48010958992 |
| Coverage 90% line and branch (fast) | JaCoCo minimum to 0.99 | "Coverage checks have not been met" | Pass shown on GitHub (about 94.6%). Failing case not yet run |
| SpotBugs, fails on High only (fast) | `failThreshold` to Medium | Fails on the 19 Medium findings | Pass shown on GitHub (34 findings, 0 High). Failing case not yet run |
| PR mutation, 85% on changed classes (mutation-pr) | PR that adds an untested class | 0% killed, job red | Checked locally, one changed class, 11 mutants, 100% killed in 54 s. Not yet run on GitHub |
| Weekly mutation, 85% (mutation) | `mutationThreshold` to 95, run manually | Fails at about 92% | Checked locally, 115 of 125 killed (92%). Not yet run on GitHub |
| Slow LocalStack and Toxiproxy (slow) | Remove `@Disabled` from the BUG 7 test | 1 failure | Pass shown on GitHub (6 tests, 1 skipped). Failing case not yet run |
| Perf gate, p95 at most 20% above baseline (slow) | Baseline to 1.00 ms | Step fails with the p95 and limit | Shown on GitHub for a missing baseline, run 48008133563. Fake baseline checked locally |
| Branch protection on main | Open a PR with a broken test | Merge blocked | Shown on GitHub, screenshots 2 and 3 |

