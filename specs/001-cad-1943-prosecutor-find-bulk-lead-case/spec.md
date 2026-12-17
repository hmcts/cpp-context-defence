# Feature Specification: Prosecutor can find and open the civil bulk LEAD case via "Find your case"

**Jira**: CAD-1943 (story, parent CAD-911 *Bulk Civil case – Progression*). Raised from CAD-1837 (withdrawn). Related: CAD-1052, CAD-1877 / CAD-2038 / RQA-17652 (E2E), CAD-2009 (group from moved cases).
**Created**: 2026-12-15. **Updated**: 2026-12-16 (D1 = option D, on-demand lookup; D7 = support advocate assignment; DF1 settled).
**Status**: Draft. D1 and D3–D6 decided. D2 no longer needed. D7 decided: (a) support advocate assignment (§7). No code has changed.
**Branches**: `cpp-context-defence` → `dev/CAD-1943`, cut from `team/civil-bulk` (all work for this story). No progression change. UI repos → main (no change expected).
**Research**: [research.md](research.md). Read it first (§10: D1 options analysis; §11: advocate assignment journey). **Plan**: [plan.md](plan.md).

---

## 0. RESUME HERE

**Decided**: D1 = **option D**: defence looks the lead up in progression when the prosecutor searches, and stores nothing (2026-12-16). D3 = block defence access to bulk cases; it looks like *case not found*. D4 = no backfill. D5 = member cases are never found. D6 = the org match applies to the lead. D7 = **(a)**: the advocate assignment journey is supported end to end; the advocate's role lookup uses the same resolver (2026-12-16). D2 (keep the lead current) is no longer needed: progression always knows the current lead.

**Next**: review this spec and the plan → (optional) comment on CAD-1943 → implement per [plan.md](plan.md) (DF2–DF7; DF1 was settled on 2026-12-16), using TDD.

## 1. Problem

A Local Authority prosecutor uploads a bulk complaints list. After summons approval, progression creates a **group**: one lead case and N member cases. The prosecutor receives the summons outcome notification with the lead defendant name and lead **case URN**. When they go to Home → *Find your case or defendant* and enter that URN, they get **"Case not found – check you've entered a valid URN"**.

Root cause (research §3): the defence context answers this search from its own `defence_case` table. That table is populated from `public.progression.prosecution-case-created`, which progression deliberately does not publish for any case with a `groupId`. Defence therefore holds no bulk case at all.

The business need (Danny, 2026-12-15) is for the prosecutor to reach **at least the lead case's CAAG**, so they can upload documents needed for the hearing.

## 2. Scope

**In scope**
- The prosecutor (non-CPS, org-matched) finds the bulk group's **lead case** (`isGroupMaster=true`) by URN via `find-non-cps-case` and lands on the prosecutor CAAG (`case-at-a-glance-cps/{urn}/prosecuting`).
- When the lead changes (case removed from group, CAD-2009 group from moved cases), the **current** lead is found.
- Defence users still cannot find bulk cases or declare representation for them (Confluence decision #4).
- The prosecutor's **advocate assignment** journey for the lead ("Assign a case" → grant access → the advocate opens the case). It works end to end (D7 = a, §5.4).
- Tests: unit, defence integration tests (progression stubbed), and an E2E scenario added to the CAD-1877/CAD-2038 suite.

**Out of scope**
- Prosecutor access to **member** (non-lead) cases by URN: they return `CASE_NOT_FOUND` (D5).
- Access for defence users, including advocates acting for the defence, to any bulk case (decision #4). Prosecution advocates assigned by the prosecutor are in scope (D7).
- Any change to progression, PCF, PCF-DLRM or the UI.
- Storing bulk cases in the defence viewstore. No event subscription, no liquibase change.
- Professional check-in, hearing changes, and UI redesign of the CAAG for bulk.
- A case once removed from the group is already registered as an individual case today (`case-removed-from-group-cases`). That behaviour is unchanged.

## 3. User scenarios and acceptance criteria

| # | Given | When | Then |
|---|---|---|---|
| AC1 | An LA prosecutor in "Non CPS Prosecutors" whose `prosecutingAuthority` matches the bulk list's prosecutor, and the bulk list approved with cases created | They search the **lead** URN on *Find your case* | They land on the lead case's CAAG (prosecuting view) |
| AC2 | As AC1 | They open the CAAG | They can upload a court document to the lead case. Existing non-CPS rules apply |
| AC3 | A prosecutor from a **different** organisation | They search the lead URN | "Your organisation is not the prosecuting authority" (`ORGANISATION_NOT_PROSECUTING_AUTHORITY`) |
| AC4 | As AC1 | They search a **member** (non-lead) URN | "Case not found…" (unchanged; D5) |
| AC5 | The lead case is **removed/moved** from the group and a new lead is assigned | The prosecutor searches the **new** lead URN | Found, and opens its CAAG. The old lead, now an individual case, is also findable as a normal civil case |
| AC6 | A new group is created from moved cases (CAD-2009) | The prosecutor searches that group's lead URN | Found |
| AC7 | A defence user | They search for the lead defendant or lead URN via *Associate or disassociate to a case* (name + DOB, with or without URN, or organisation name), or any other defence-user lookup by URN or case | Same outcome as when the case does not exist: no result, or `CASE_NOT_FOUND`. Nothing reveals that a bulk case exists (D3, decision #4) |
| AC8 | Single (non-bulk) civil and crime cases | Any of the above journeys | Behaviour is unchanged (regression). No extra call to progression when the URN is in `defence_case` |
| AC9 | Progression is unavailable or errors during the fallback lookup | The prosecutor searches a URN not in `defence_case` | `CASE_NOT_FOUND` (or the existing technical-error handling). No partial or misleading result |
| AC10 | An org-matched LA prosecutor has assigned a prosecution advocate to the lead via "Assign a case" | The advocate searches the lead URN on *Find a case* (`find-advocate-case`) | They land on the lead's CAAG in the prosecuting view and can upload documents as an assigned prosecution advocate |
| AC11 | As AC10, and the assignment is then removed | The advocate searches the lead URN | "Case not found…" (unchanged revocation behaviour) |

## 4. Functional requirements

- **FR1** Defence adds a **prosecutor-only** URN resolver, `ProsecutorCaseResolver`, with two entry points (see FR2):
  1. Look up `defence_case` by URN, as today (`DefenceQueryService.getCaseId`). If found, return it. No progression call.
  2. Otherwise call `progression.query.case-exist-by-caseurn` (admin request) to get the `caseId` for the URN. If none, return not found.
  3. Fetch the case (`progression.query.prosecutioncase`, admin request) and accept it **only if** `prosecutionCase.isGroupMaster == true`. Anything else returns not found. This covers members (D5) and any non-group case that is in progression but not in defence.
- **FR2** The resolver is used **only** by the prosecutor journey:
  - `defence.case-for-prosecutor-assignment` (`DefenceQueryView.findCaseForProsecutorAssignment`);
  - `advocate.query.prosecutioncase-prosecutor-caag`, both API (`CpsCaseAccessQueryApi`) and view (`CpsCaseAccessQueryView`);
  - the assigned prosecution advocate's role lookup `advocate.query.role-in-case` (FR8).

  `DefenceQueryService.getCaseId(urn)` and every defence-user query stay unchanged.

  Every organisation group, defence lawyers included, may call these queries. So the resolver has two entry points:
  - `resolveCaseIdForNonCpsProsecutor` for `case-for-prosecutor-assignment`: the progression fallback runs **only** when the logged-in user is in "Non CPS Prosecutors". Anyone else gets `CASE_NOT_FOUND` for a bulk case, as for an unknown case. Without this gate a defence lawyer would get `ORGANISATION_NOT_PROSECUTING_AUTHORITY` plus the prosecutor's name, revealing that the case exists (D3).
  - `resolveCaseIdForProsecution` for the prosecutor CAAG and `role-in-case`: no group gate, because assigned advocates can be in any advocate or defence group. These callers already check prosecution access to the resolved case. In the prosecutor CAAG an unknown case, or a case whose prosecutor cannot be found, now returns 403, the same as a case the user may not see (previously a 500).
- **FR3** After the resolver returns a `caseId`, the existing logic runs unchanged: prosecutor resolution (`getProsecutorOrProsecutionCaseAuthorityID`), reference data, and org match (`validateNonCPSUserOrg` / `validateNonCPSUser`) (D6).
- **FR4** Nothing about a bulk case is written to the defence viewstore. No new subscription, command, event or liquibase changeset.
- **FR5** Defence users get no new path to bulk cases (D3). Because no bulk case exists in `defence_case` or `defence_client`, every defence-user search and lookup already returns "not found". The only change needed is regression tests that prove it.
- **FR6** Failure handling: if a progression call in FR1 fails or returns an unexpected payload, the resolver returns not found and logs a warning (case id/URN only, no personal data). It doesn't throw.
- **FR7** Duplicate URNs: **decided 2026-12-16 (DF1):** a bulk lead's URN is never shared with another case. So `progression.query.case-exist-by-caseurn` is used as is. It returns the first search row (`ProsecutionCaseQuery.java:722`), and multiple rows for one case (one per defendant) all carry the same caseId. Case detail comes from `progression.query.prosecutioncase`, which is good enough; no lighter query is needed.
- **FR8** Advocate assignment (D7 = a): the advocate's URN lookups also use the resolver: `advocate.query.role-in-case` (`CpsCaseAccessQueryView.findAdvocatesRoleInCase:236`) and therefore the advocate branch of the prosecutor CAAG (`CpsCaseAccessQueryApi.isNotInAdvocateRole`). The resolver still returns only the group master, and the advocate's existing prosecuting-assignment check (`isProsecutingTheCaseWithActiveAssignments`) still decides access. Assignment, removal and expiry are already by caseId and need no change. The defence-user branch of `role-in-case` (`authorizedDefendantIds`) stays empty because no `defence_client` rows exist, so D3 holds.

## 5. Design

### 5.0 Chosen approach: option D (on-demand lookup)

```
UI find-non-cps-case ─▶ defence.query.case-for-prosecutor-assignment
                          └─ resolveCaseIdForNonCpsProsecutor(urn)
                               ├─ defence_case.urn hit ─────────────▶ caseId   (today's path, unchanged)
                               └─ miss, user in Non CPS Prosecutors ─▶ progression.query.case-exist-by-caseurn ─▶ caseId?
                                          └─▶ progression.query.prosecutioncase ─▶ isGroupMaster?
                                                 ├─ true  ─▶ caseId
                                                 └─ false ─▶ CASE_NOT_FOUND
                          └─ existing org match (D6) ─▶ success | ORGANISATION_NOT_PROSECUTING_AUTHORITY
UI case-at-a-glance-cps/{urn}/prosecuting ─▶ advocate.query.prosecutioncase-prosecutor-caag
                          └─ same resolver (API + view) ─▶ existing org check ─▶ CAAG from progression
UI find-advocate-case ─▶ advocate.query.role-in-case (FR8)
                          └─ same resolver ─▶ existing prosecuting-assignment check ─▶ prosecuting | not found
```

### 5.1 Options considered (D1)

Full analysis in research §10.

| Option | What | Verdict |
|---|---|---|
| A | Stop suppressing `public.progression.prosecution-case-created` for the lead | Rejected: also reaches PCF (likely a no-op, unproven) and PCF-DLRM; needs storage, D2 and D3 work |
| B | Defence subscribes to `group-prosecution-cases-created {groupId}` and queries progression | Rejected: read-before-write race; needs storage, D2 and D3 work |
| C | New `public.progression.group-master-case-created` | Rejected: two repos, ~9d; needs storage, D2 and D3 work |
| **D** | **Prosecutor URN lookup falls back to progression; accept only the group master** | **Chosen**: defence only, ~4.75d incl. advocate assignment, no storage; D2 and D3 are satisfied by construction |
| E | Add the lead case to `group-prosecution-cases-created` (additive field) | Rejected: two repos; needs storage, D2 and D3 work |
| F | Defence consumes a private progression event, or the UI calls progression directly | Rejected: breaks context boundaries, or skips the org match |

### 5.2 Why no storage

- Defence keeps no copy of bulk cases. So no defence-user query (85 in `DefenceClientRepository`, plus the `defence_case` lookups) can return one. The two prosecutor queries that defence users may also call are gated (FR2), so D3 holds there too.
- Progression is the source of truth for which case is the group master. So a lead change (`newGroupMaster`, CAD-2009) needs no defence work (former D2, FR4/FR5).
- The prosecutor journey already depends on progression at search time (prosecutor resolution and CAAG content), so there is no new availability dependency.

### 5.3 Trade-offs accepted

- A synchronous cross-context call on the **miss** path only: two admin queries when the URN is not in `defence_case`. Hits, so all single civil and crime cases, are unchanged (AC8).
- It departs from the defence pattern of keeping its own projection. This is accepted for a lead-only, prosecutor-only scope. If prosecutor access to bulk cases grows (for example to member cases), revisit option C.
- Every miss on *Find your case*, typos included, now costs one progression call (`case-exist-by-caseurn`). The second call happens only when progression knows the URN.
- A CPS prosecutor who searches a bulk lead URN gets `ORGANISATION_NOT_PROSECUTING_AUTHORITY`, the same as for a single civil LA case today.

### 5.4 Advocate assignment journey (D7)

See research §11 for the trace. The prosecutor-side "Assign a case" screen (`/defence/assign-case`) calls the same `case-for-prosecutor-assignment` query as *Find your case*. It then routes to `grant-access/{caseId}` and sends `defence.command.advocate.assign-case`. The command validates the case through **progression by caseId** (prosecution authority, org match), not through `defence_case`. The resulting `prosecution_organisation_access` / `prosecution_advocate_access` rows are keyed by `case_id` and have no foreign key to `defence_case`. So, with FR1–FR2 alone:

| Step | Bulk lead with D (FR1–FR2 only) |
|---|---|
| Prosecutor "Assign a case" → search the lead URN | Found (fallback) → grant-access page |
| Assign an advocate by email | Succeeds; access rows written for the lead caseId |
| Advocate "Find a case" → `role-in-case` by URN | `getCaseId(urn)` → `defence_case` miss → **no role → "Case not found"** |
| Advocate CAAG | Fails (role check by URN) |

What defence stores in this journey: only the **assignment** rows (who may prosecute which caseId), written by the existing assignment events. It stores no case or defendant data.

| | (a) Support | (b) Block |
|---|---|---|
| Change | Use the resolver in `findAdvocatesRoleInCase` (and so in the advocate CAAG role check) | Check `isGroupMember` in `CaseAccessCommandApi` for both assign commands; decide the UX for the grant-access page |
| Effort | ~1d incl. tests | ~0.5–0.75d incl. tests |
| Business fit | LA prosecutors can instruct counsel for bulk hearings, the same as for single civil cases | Prosecutors handle the lead themselves |
| Risk | The advocate also sees the CAAG of a bulk lead (same U1 checks). After a lead change the assignment stays on the old case (now individual), so re-assign the new lead | The grant-access page needs a check or the submit fails late; assign-by-hearing needs the same check |
| D3 (defence block) | Unaffected: the defence-user branch has no `defence_client` rows | Unaffected |

**Decided 2026-12-16: (a).** It is the natural continuation of the prosecutor journey, and it costs little. Decision #4 restricts **defence** users only. A prosecution advocate is acting for the prosecutor.

## 6. Non-functional

- No UI change expected (research §2). Verify that the CAAG renders for a civil group lead (U1).
- No data migration and no backfill (D4 is moot: nothing is stored).
- Logging: the resolver logs at info level when it resolves via progression (URN and caseId only).
- Performance: there is no cost on hits. On a miss, there are at most two admin queries to progression. `progression.query.prosecutioncase` also loads hearings. This was accepted as good enough (DF1, 2026-12-16).

## 7. Decisions

| # | Decision | Outcome | Owner |
|---|---|---|---|
| D1 | Mechanism | **Decided 2026-12-16: option D**: on-demand lookup in progression, prosecutor-only, group master only | User |
| D2 | Keep the lead current when it changes | **Not needed**: progression's current `isGroupMaster` is read at search time | — |
| D3 | Defence exposure to the lead | **Decided 2026-12-15: block.** Met by construction: nothing is stored (FR5) | User |
| D4 | Backfill existing bulk groups | **Decided 2026-12-15: no backfill.** Moot: nothing is stored | User |
| D5 | Member cases | **Decided 2026-12-15:** a member URN gives plain `CASE_NOT_FOUND` (FR1 step 3) | User |
| D6 | Org match | **Decided 2026-12-15:** the org match applies to the lead (FR3, AC3). Still verify in STE with CAD-1877 data that the bulk lead's prosecutor resolves in reference data | User / QA |
| D7 | Advocate assignment for the bulk lead (§5.4, FR8) | **Decided 2026-12-16: (a) support.** The resolver is also used for the advocate's role lookup. (b) block was rejected | User |

## 8. Risks

- Prosecutor resolution for a civil bulk lead (`getProsecutorOrProsecutionCaseAuthorityID`) is not verified (research §8). If it fails, the result is `ORGANISATION_NOT_PROSECUTING_AUTHORITY` or `CASE_NOT_FOUND`.
- The prosecutor CAAG for a group lead may show a "bulk" defendant or pull related data (timeline, associated organisation) that behaves differently. `defence.query.associated-organisation` returns an empty association for a defendant that defence doesn't know (`DefenceAssociationQueryView.java:65-79`). Covered by an IT and E2E.
- Progression's access control for `case-exist-by-caseurn` allows "System Users". Defence calls it with `requestAsAdmin`, as it does for its other progression queries. Confirm in the IT.
- FR1–FR2 without FR8 leave advocate assignment half-working: the assignment succeeds, but the advocate can't find the case. Ship them together.
- Assign-by-hearing (`assign-case-by-hearing-listing`) picks cases by caseId from a hearing list and doesn't go through `case-for-prosecutor-assignment`. Whether a bulk lead appears in that list isn't traced. Verify in QA that it works for the lead.
- Any other prosecutor screen reached from the CAAG that resolves the case by URN through `DefenceQueryService.getCaseId` would fail for a bulk lead. Check for one in DF2 and U1, and route it through the resolver.
