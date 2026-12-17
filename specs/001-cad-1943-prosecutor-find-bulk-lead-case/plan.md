# Implementation Plan: CAD-1943 (prosecutor finds the civil bulk lead case)

**Spec**: [spec.md](spec.md). **Research**: [research.md](research.md).
**Decided**: D1 = option D, on-demand lookup in progression (2026-12-16). D3 = block defence: no storage, plus the group gate on find-case (spec FR2). D4 = no backfill (moot). D5 = members not found. D6 = org match applies. D2 is not needed. D7 = (a): support advocate assignment (DF7).
**Task IDs**: defence DF*, UI U*, test T*. D1–D7 always mean spec decisions.
**Repo**: `cpp-context-defence` @ `dev/CAD-1943` (from `team/civil-bulk`) only. No progression, PCF or UI change.
**Approach**: TDD. Write the failing unit test first in each task.

---

## 1. Defence — `cpp-context-defence` @ `dev/CAD-1943`

| # | Task | Files | Est. |
|---|---|---|---|
| DF1 | ~~Spike~~ **Done 2026-12-16 (user decision).** (a) A bulk lead URN never collides with another case, so use `progression.query.case-exist-by-caseurn`. (b) `progression.query.prosecutioncase` is good enough for `isGroupMaster`. Recorded in spec FR1/FR7 | — | 0d |
| DF2 | Add `ProgressionService.findGroupMasterCaseIdByUrn(metadata, urn): Optional<UUID>` in the shared external-query service. It makes the admin requests `progression.query.case-exist-by-caseurn` then `progression.query.prosecutioncase`, and returns the caseId only if `isGroupMaster == true`. It returns empty on no match, a member case, a non-group case, or any error (FR6). Also grep the prosecutor-side query handlers for other `getCaseId(urn)` callers reachable from the prosecutor CAAG, and list them | `defence-external-query-service/.../service/ProgressionService.java` | 0.5d |
| DF3 | **Done.** New `ProsecutorCaseResolver`: `defence_case` first, then DF2. `resolveCaseIdForNonCpsProsecutor` (find-case) uses the fallback only for "Non CPS Prosecutors"; `resolveCaseIdForProsecution` (CAAG, role-in-case) has no gate. `getCaseId(urn)` unchanged | `defence-query-view/.../ProsecutorCaseResolver.java` | 0.5d |
| DF4 | Use the resolver in `findCaseForProsecutorAssignment`, and in the prosecutor CAAG in both API and view (plus any caller DF2 found) | `DefenceQueryView.java:367`, `CpsCaseAccessQueryApi.java:195`, `CpsCaseAccessQueryView.java:313` | 0.5d |
| DF5 | Unit tests. **ProgressionService**: master → id; member → empty; non-group → empty; unknown URN → empty; progression error → empty. **Resolver**: a `defence_case` hit makes no progression call. **Assignment query**: lead + org match → success; lead + wrong org → `ORGANISATION_NOT_PROSECUTING_AUTHORITY`; member → `CASE_NOT_FOUND`. **CAAG**: lead → content; member → not found | `ProgressionServiceTest`, `DefenceQueryServiceTest`, `DefenceQueryViewTest`, `CpsCaseAccessQueryApiTest`, `CpsCaseAccessQueryViewTest` | 0.75d |
| DF6 | IT `FindBulkLeadCaseForProsecutorIT`, with the progression queries stubbed. Cases: lead found; member → `CASE_NOT_FOUND`; wrong org → `ORGANISATION_NOT_PROSECUTING_AUTHORITY`; new lead after a change → found (stub returns `isGroupMaster` on the new case); prosecutor CAAG for the lead returns 200. **D3 regression**: defence-user associate search (name + DOB ± URN, org name) and defence CAAG/IDPC by lead URN → identical to an unknown case; **no** `defence_case` or `defence_client` rows written | `defence-integration-test` | 1d |

### Advocate assignment (D7 = a)

| # | Task | Files | Est. |
|---|---|---|---|
| DF7 | Use the resolver in `findAdvocatesRoleInCase`. This also fixes the advocate branch of the prosecutor CAAG (`isNotInAdvocateRole`). Unit tests: an advocate with an active prosecuting assignment on the lead → `prosecuting`; without an assignment → no role; a member URN → no role; a defence user → `authorizedDefendantIds` empty. IT: prosecutor assigns an advocate to the lead (`assign-case`) → the advocate's `role-in-case` by lead URN → `prosecuting` → advocate CAAG 200; after `remove-case-assignment` → not found (AC10, AC11) | `CpsCaseAccessQueryView.java:232-238`, `CpsCaseAccessQueryViewTest`, `CpsCaseAccessQueryApiTest`, `FindBulkLeadCaseForProsecutorIT` | 1d |

## 2. UI — no planned change

| # | Task | Est. |
|---|---|---|
| U1 | Verify in STE that `cpp-ui-defence` `case-at-a-glance-cps` renders a civil group lead in the prosecutor view, and in the assigned advocate's view: timeline, `getAssociatedOrganisation` per defendant, document upload. Check whether assign-by-hearing lists the bulk lead. Check that no follow-on prosecutor screen resolves by URN through `getCaseId`. Raise a follow-up only if something breaks | 0.5d |

## 3. Test and E2E

| # | Task | Est. |
|---|---|---|
| T1 | Add AC1–AC7, AC9, AC10 and AC11 to the CAD-1877/CAD-2038 E2E pack (QA: RQA-17652). Include the org-match check (D6, AC3) and the "bulk case move" lead change (AC5) | QA |
| T2 | Regression (AC8): single civil and crime cases through find-non-cps-case and defence associate | QA |

## 4. Knowledge base (flywheel)

- cp-meta-arch: record that progression suppresses `public.progression.prosecution-case-created` for group cases, and that defence resolves bulk leads for prosecutors on demand. Put it in `changes/2026-11-civil-cases/current-state.md` and in the defence component contracts (new dependency on `progression.query.case-exist-by-caseurn`). Do this after merge, with user approval.

## 5. Estimate summary

| Area | Dev days |
|---|---|
| Defence (DF1–DF6) | ~3.25 |
| Advocate assignment (DF7) | ~1 |
| UI verification (U1) | ~0.5 |
| **Total dev** | **~4.75 days**, plus QA E2E and review/CI |

The previous option C plan was ~9.25d across two repos.

## 6. Delivery sequence

1. (Optional) Comment on CAD-1943 with the chosen approach for Danny, Supriya and Matthew.
2. DF2–DF7 on `dev/CAD-1943`, in one PR to `team/civil-bulk`. FR1–FR2 must not ship without DF7.
3. Deploy to STE, then run U1 and T1/T2.
4. Retest the CAD-1837 scenario and close it.
