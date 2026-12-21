# Project Rules for AI Agents

1. **Follow `docs/spec.md`:** Treat `docs/spec.md` as the single source of truth for Phase 2. For ML request and response fields, the code in `sleep-ml-service/` wins over `docs/spec.md`. Do not build features listed as out of scope.
2. **One build step at a time:** Complete the build steps in `docs/spec.md` §9 strictly one step at a time. Do not combine steps or start the next step early.
3. **Plan and wait for OK before coding:** Before creating or editing code for any step, present a short plan (scope, files to change, decisions, and any blockers or spec mismatches) and wait for the user's explicit OK.
4. **Never change ML model logic:** Do not modify model files, feature engineering, smoothing, calibration, thresholds, or prediction logic in `sleep-ml-service/`. If nulls, epoch gaps, or ML constraints conflict with `docs/spec.md`, stop and report them.
5. **Test and show the output:** After implementing each step, run the relevant build, test, or endpoint checks and show the actual output.
6. **Update `docs/progress.md` after each step:** Record what was completed, key files changed, verification output summary, known issues/blockers, and the next step in `docs/progress.md`.
