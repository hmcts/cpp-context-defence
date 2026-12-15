# Feature Specification: Prosecutor can find and open the civil bulk LEAD case via "Find your case"

**Jira**: CAD-1943 (story, parent CAD-911 *Bulk Civil case – Progression*). Raised from CAD-1837 (withdrawn). Related: CAD-1052, CAD-1877 / CAD-2038 / RQA-17652 (E2E), CAD-2009 (group from moved cases).
**Created**: 2026-12-15
**Status**: Draft. D3–D6 decided 2026-12-15; D1 and D2 still open (§7). No code has changed.
**Branches**: `cpp-context-defence` → `team/bulk` (created locally from main; no remote branch yet). `cpp-context-progression` → `team/civil-bulk`. UI repos → main (no change expected).
**Research**: [research.md](research.md). Read it first. **Plan**: [plan.md](plan.md).

---

## 0. RESUME HERE (paused 2026-12-15)

**Decided**: D3 = block defence access to group leads; it looks like *case not found*. D4 = no backfill (no prod data). D5 = member cases are never stored in `defence_case`. D6 = the org match applies to the lead.

**Open, for the user to decide:**
1. **D1 — mechanism** (§5.1): A = reuse `public.progression.prosecution-case-created` (also reaches PCF and PCF-DLRM); B = defence queries progression on `group-prosecution-cases-created` (read-before-write race); **C = new `public.progression.group-master-case-created` (recommended)**.
2. **D2 — keep the lead current** when it changes (`newGroupMaster` on case removal; `group-created-from-moved-cases`, CAD-2009). Recommended: yes. Without it, `group_id` and DF5–DF6 can be dropped.
3. Review the storage design in §5.2: lead stored as a `defence_case` row with `is_group_master` + `group_id` (changeset 043) and **no `defence_client` rows**. Single civil = `is_civil=true AND is_group_member=false`.

**Next steps after D1/D2**: commit the spec on `team/bulk` → (optional) comment on CAD-1943 → implement per [plan.md](plan.md) (progression P1–P4 first, then defence DF1–DF10).

## 1. Problem

A Local Authority prosecutor uploads a bulk complaints list. After summons approval, progression creates a **group**: one lead case and N member cases. The prosecutor receives the summons outcome notification with the lead defendant name and lead **case URN**. When they go to Home → *Find your case or defendant* and enter that URN, they get **"Case not found – check you've entered a valid URN"**.

Root cause (research §3): the defence context answers this search from its own `defence_case` table. That table is populated from `public.progression.prosecution-case-created`, which progression deliberately does not publish for any case with a `groupId`. Defence therefore holds no bulk case at all.

The business need (Danny, 2026-12-15) is for the prosecutor to reach **at least the lead case's CAAG**, so they can upload documents needed for the hearing.

## 2. Scope

**In scope**
- Register the bulk group's **lead case** (`isGroupMaster=true`) in the defence context. Keep it registered when the lead changes.
- The prosecutor (non-CPS, org-matched) finds the lead by URN via `find-non-cps-case` and lands on the prosecutor CAAG (`case-at-a-glance-cps/{urn}/prosecuting`).
- Keep defence users from finding bulk cases or declaring representation for them (Confluence decision #4), including the lead once it exists in defence.
- Tests: unit, defence and progression integration tests, and an E2E scenario added to the CAD-1877/CAD-2038 suite.

**Out of scope**
- Prosecutor access to **member** (non-lead) cases by URN. Member cases are **not** stored in the defence case table, so searching a member URN returns `CASE_NOT_FOUND` (D5).
- Defence or advocate access to any bulk case (decision #4).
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
| AC8 | Single (non-bulk) civil and crime cases | Any of the above journeys | Behaviour is unchanged (regression) |

## 4. Functional requirements

- **FR1** Progression publishes a new public event `public.progression.group-master-case-created`. It carries the same `prosecutionCase` payload as `prosecution-case-created`, and is raised from the `progression.event.prosecution-case-created` handler when `groupId != null && isGroupMaster == true`. The existing suppression of `public.progression.prosecution-case-created` for group cases stays, so PCF and PCF-DLRM are unaffected.
- **FR2** Defence subscribes to FR1 and sends `defence.command.prosecution-case-receive-details` for the lead, with `isGroupMember=true`, `isGroupMaster=true` and `groupId`.
- **FR3** Defence persists `isGroupMaster` and `groupId` on `defence_case` (new liquibase changeset `043`). They flow through `CaseDetails` → `ProsecutionCaseReceived` → `CaseEventListener`.
- **FR4** On `public.progression.case-removed-from-group-cases`, when `newGroupMaster` is present, defence also registers the new master as in FR2. The existing handling of `removedCase` stays.
- **FR5** On `public.progression.group-created-from-moved-cases`, defence fetches the lead (`leadCaseId`) with `ProgressionService.getProsecutionCaseByCaseId` and registers it as in FR2.
- **FR6** Only the lead is ever stored in `defence_case` for an active group. Member cases are never registered (D5). `findCaseForProsecutorAssignment` still returns `CASE_NOT_FOUND` for a group case that is not the master, as a defensive check; the prosecutor CAAG query applies the same rule. The existing org match (`validateNonCPSUserOrg`: "Non CPS Prosecutors" group with `prosecutingAuthority` equal to the case prosecutor's short name) must apply unchanged to the lead (D6).
- **FR7** Defence users are blocked from group lead cases, and the block looks like *case not found* (D3):
  - every defence-user search query in `DefenceClientRepository`/`DefenceQueryService` excludes cases with `isGroupMember=true`. The ones that don't today are the URN-based and no-`isCivil` variants (research §5). The response is the same as a search with no match;
  - any defence-user lookup by URN or case id (e.g. associate, IDPC access, defence CAAG) that resolves to a group case returns the same "not found" response it gives for an unknown case. It does not return a forbidden or bulk-specific error;
  - defence assignment and representation commands for a group case are rejected with the not-found outcome.
- **FR8** Re-delivery is idempotent. Receiving the same lead twice, or receiving the lead and later its removal, leaves one consistent `defence_case` row.

## 5. Design

### 5.0 Chosen approach (recommended: option C, pending D1)

```
progression (team/civil-bulk)                       defence (team/bulk)
progression.event.prosecution-case-created
  ├─ groupId == null      → public.progression.prosecution-case-created   (unchanged) ─▶ receive-details
  └─ isGroupMaster == true → public.progression.group-master-case-created (NEW)       ─▶ receive-details(isGroupMaster)
progression.event.case-removed-from-group-cases
  └─ public.progression.case-removed-from-group-cases (unchanged payload)              ─▶ removedCase  (today)
                                                                                       ─▶ newGroupMaster (NEW)
public.progression.group-created-from-moved-cases {leadCaseId}                         ─▶ query case → receive-details (NEW)

UI find-non-cps-case → defence.case-for-prosecutor-assignment → defence_case(urn, isGroupMaster) → CAAG
```

### 5.1 Options considered (D1)

| Option | What | Pros | Cons |
|---|---|---|---|
| A | Publish existing `public.progression.prosecution-case-created` for the lead | Smallest change: one line in progression, none in defence subscription | PCF and PCF-DLRM also consume it. Their group-case behaviour isn't analysed; there's a risk of duplicate processing or a wrong status for a group lead |
| B | Defence subscribes to existing `public.progression.group-prosecution-cases-created {groupId}` and queries `progression.query.group-cases` for the lead | Defence-only change | Race: the event is raised from `court-proceedings-initiated` and the progression viewstore may not hold the cases yet. Needs retry or redelivery logic. Two extra calls |
| **C (rec.)** | New public event for the lead with the full case payload | No race, no impact on other consumers, explicit contract | Touches two repos, plus a new public schema |

### 5.2 How the lead is stored in defence, and told apart from a single civil case

**Table `defence_case`** (`DefenceCase.java`). Today it has `id, urn, prosecution_authority_code, is_civil, is_group_member` (042). Changeset 043 adds `is_group_master boolean default false` and `group_id uuid null`.

Example rows (synthetic values):

| Case | id | urn | prosecution_authority_code | is_civil | is_group_member | is_group_master | group_id | `defence_client` rows |
|---|---|---|---|---|---|---|---|---|
| Crime case | c1 | `<URN-CRIME>` | `<PA-1>` | false | false | false | null | yes, per defendant (today) |
| Single civil case | c2 | `<URN-CIVIL>` | `<PA-LA>` | **true** | **false** | false | null | yes, per defendant (today) |
| **Bulk lead (new)** | c3 | `<URN-LEAD>` | `<PA-LA>` | **true** | **true** | **true** | g1 | **none** |
| Bulk member | — | — | — | — | — | — | — | not stored (D5) |
| Case removed from group (today's path) | c4 | `<URN-REMOVED>` | `<PA-LA>` | true | false (forced) | false | null | yes: it is now an individual civil case |

**Rule**: `is_group_member = true` means a bulk case. With D5, the only such rows are leads, and `is_group_master = true` makes that explicit. A single civil case is `is_civil = true AND is_group_member = false`.

**Why store the lead without defendants**: `receiveDetails` normally creates a `DefenceClient` per defendant. 85 queries in `DefenceClientRepository` search those rows, and only 18 join `defence_case`. Not storing the lead's defendant removes the lead from every defence-user name/DOB/organisation search by construction, which delivers D3 without auditing all 85 queries. The prosecutor journey does not need them:
- `findCaseForProsecutorAssignment` uses only `defence_case.urn`;
- the prosecutor CAAG content comes from progression;
- the CAAG's `defence.query.associated-organisation` returns an empty association for an unknown defendant (`DefenceAssociationQueryView.java:65-79`).

Verify the CAAG in STE (U1).

**Why `group_id`**: when the lead changes (D2), the new lead arrives with the same `group_id`. Defence sets `is_group_master = false` on any other row for that group, or deletes it, so only one lead row per group exists. Without `group_id`, defence cannot find the stale lead.

**Where the flags are read**:

| Path | Single civil (c2) | Bulk lead (c3) |
|---|---|---|
| Prosecutor `case-for-prosecutor-assignment` | found, then org match | found, then org match (D6) |
| Prosecutor CAAG `prosecutioncase-prosecutor-caag` | allowed after org match | allowed after org match |
| Defence-user lookups by URN or case id (`defence_case` only, e.g. IDPC/CAAG for defence) | as today | `is_group_member = true` → same response as an unknown case (D3) |
| Defence-user searches via `defence_client` | as today | no rows → nothing found (D3) |
| Defence associate / representation commands | as today | case or defendant unknown → not found (D3) |

**Write path**:
```
group-master-case-created(prosecutionCase{groupId:g1, isGroupMember:true, isGroupMaster:true, isCivil:true, defendants:[…]})
 → DefenceClientMapEventProcessor  → defence.command.prosecution-case-receive-details
     caseDetails{caseId:c3, prosecutorCaseReference:<URN-LEAD>, prosecutor, isCivil:true, isGroupMember:true, isGroupMaster:true, groupId:g1}
     defendants: []   ← dropped for a group master
 → CaseDefenceClientMap.receiveDetails → ProsecutionCaseReceived{caseId, urn, prosecutingAuthority, isCivil, isGroupMember, isGroupMaster, groupId}
 → CaseEventListener → upsert defence_case c3; clear is_group_master on other rows with group_id g1
```
`removedCase` from `case-removed-from-group-cases` is registered with `isGroupMember=false, isGroupMaster=false, groupId=null`, plus its defendants, so it becomes a normal civil case.

## 6. Non-functional

- No UI change expected (research §2). Verify the CAAG renders for a civil group lead.
- Data migration: additive columns `is_group_master boolean default false` and `group_id uuid null` on `defence_case`. Rollback is to drop the columns.
- No backfill (D4): there is no bulk data in prod. Test environments re-create bulk data after deploy.

## 7. Open decisions

| # | Decision | Recommendation | Owner |
|---|---|---|---|
| D1 | Mechanism: A / B / C (§5.1) | **C**: new `public.progression.group-master-case-created` | Dev + progression team |
| D2 | Keep the lead current when it changes (FR4, FR5) | **Yes**. Otherwise AC5 and AC6 fail after a bulk case move | Danny / BA |
| D3 | Defence exposure to the lead | **Decided 2026-12-15: block.** Defence users get the same response as for a non-existent case (FR7) | User |
| D4 | Backfill existing bulk groups | **Decided 2026-12-15: no backfill.** No bulk data exists in prod; re-create test data | User |
| D5 | Member cases | **Decided 2026-12-15:** member cases are not stored in the defence case table; a member URN gives plain `CASE_NOT_FOUND` | User |
| D6 | Org match | **Decided 2026-12-15:** the org match must apply to the lead (FR6, AC3). Still verify in STE with CAD-1877 data that the bulk lead's prosecutor resolves in reference data | User / QA |

## 8. Risks

- Prosecutor resolution for a civil bulk lead (`getProsecutorOrProsecutionCaseAuthorityID`) is not verified (research §8). If it fails, the result is `ORGANISATION_NOT_PROSECUTING_AUTHORITY` or `CASE_NOT_FOUND`.
- The prosecutor CAAG for a group lead may show a "bulk" defendant or pull related data (timeline, associated organisation) that behaves differently. Covered by an IT and E2E.
- CAD-2009 (`group-created-from-moved-cases`) is only on progression `team/civil-bulk`. FR5 depends on its merge order.
- D3 and D5 interaction: a case removed from the group is registered today from `removedCase`. If that payload still has `isGroupMember=true` or a `groupId`, FR7 would hide a case that is now individual. Verify the `removedCase` flags in a progression IT, and force `isGroupMember=false` and `isGroupMaster=false` in defence for `removedCase` if needed (part of DF5).
