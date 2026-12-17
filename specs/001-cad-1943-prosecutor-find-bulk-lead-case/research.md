# Research: CAD-1943 — Prosecutor "Find your case" for civil bulk (lead case)

**Date**: 2026-12-15
**Refs read**: `cpp-context-defence` origin/main at the time of research on 2026-12-15 (development is now on `team/civil-bulk`), `cpp-context-progression` origin/team/civil-bulk, `cpp-ui-home` origin/team/civil-bulk, `cpp-ui-defence` origin/main. Knowledge base: `cp-meta-arch` (main), `cp-knowledge-store` graph (built 2026-11-10).
**Sources**: Jira CAD-1943 (+ comments), CAD-1837 (withdrawn bug, curl evidence), CAD-911 (parent), Confluence *Civils Tranche 2 (including BULK) gaps/things to do* (page 275193389, v28).

---

## 1. Requirement as clarified

- AC1: a Prosecutor (Local Authority, `GrantAccess BULK_CASE`) who uploaded a bulk complaints list, approved in boxwork (SA) with cases created and the summons outcome notification received (lead defendant name + case URN), can use Home → *Find your case or defendant*, enter the URN and reach the CAAG.
- Danny Fischbach (2026-12-15 comment): the goal is that prosecutors can reach **at least the LEAD case** so they can upload extra hearing documents. A lead-only solution is acceptable.
- Defence: Confluence business decision #4 (CLOSED): *"Defence will not be able to find bulk defendant or declare representation for bulk defendant."* Danny will accept defence seeing the **lead only** as a compromise if it can't be avoided, but there is no defence requirement.
- Not professional check-in (Supriya, 2026-11-18). It's the Home → find-non-cps-case journey.
- The ticket estimate covers tech analysis plus an implementation estimate. Danny decides whether it becomes a CR.

## 2. Current journey (as built)

| Step | Where | Evidence |
|---|---|---|
| Home link `find-non-cps-case` → `/defence/assign-case/find-non-cps-case` | cpp-ui-home | `src/app/home/user-service-feature-url.pipe.ts:11`; rendered from users-groups `get-user-services` feature data (`home.component.ts:32-36`) |
| Route guard `NonCPSProsecutor / ViewCase` | cpp-ui-defence | `assign-case-cps.routes.ts:46-55`, `config/user-permissions.ts:8-11` |
| `GET /defence/case/{urn}` `application/vnd.defence.query.case-for-prosecutor-assignment+json` | cpp-ui-defence | `core/services/defence/defence.service.ts:230-240`, effect `store/assign-case-cps.effects.ts:36-102` |
| On success (non-CPS) navigate to `/assign-case/case-at-a-glance-cps/{urn}/prosecuting` | cpp-ui-defence | `assign-case-cps.effects.ts:68-69` |
| CAAG via `application/vnd.advocate.query.prosecutioncase-prosecutor-caag+json` | cpp-ui-defence → defence | `case-at-a-glance-cps.guard.ts:42-77`; `CpsCaseAccessQueryApi.java:191-208` (org match `validateNonCPSUser`, copies `isGroupMaster`/`isGroupMember` at :457-458) |
| Query handler | defence | `DefenceQueryView.findCaseForProsecutorAssignment` `DefenceQueryView.java:367-389` → `DefenceQueryService.getCaseId(urn)` `:149-155` → `DefenceCaseRepository.findOptionalByUrn` |

Error messages: `CASE_NOT_FOUND` → "Case not found - check you've entered a valid URN"; `ORGANISATION_NOT_PROSECUTING_AUTHORITY` → "Your organisation is not the prosecuting authority" (`find-case.component.ts:94-111`). The API answers 200 with an `error` body, not 4xx.

cp-meta-arch documents this journey: `capabilities/give-defence-and-advocates-access/how-it-works.md:174-260` ("Non-CPS prosecutors get a third door"). URN is the only way in. There's no search or case list.

## 3. Root cause of CASE_NOT_FOUND (HIGH confidence, code-read; not run)

1. Defence creates its `defence_case` row (id, urn, prosecutingAuthority, isCivil, isGroupMember) **only** from `public.progression.prosecution-case-created` (`subscriptions-descriptor.yaml:111` → `DefenceClientMapEventProcessor.java:68-72` → `defence.command.prosecution-case-receive-details` → `CaseDefenceClientMap.receiveDetails` → `ProsecutionCaseReceived` → `CaseEventListener.java:21-25`). It also creates one from `public.progression.case-removed-from-group-cases` (`:74-78`, the **removed** case only).
2. Progression **suppresses** that public event for every case with a `groupId`, lead included. See `ProgressionEventProcessor.java:68-73` (`if (isNull(prosecutionCase.getGroupId()))`) on team/civil-bulk and main. `ProgressionEventProcessorTest:192-210` asserts it.
3. Instead, on group creation progression publishes only `public.progression.group-prosecution-cases-created` with payload `{groupId}` (`CourtProceedingsInitiatedProcessor.java:113-122`). **Defence does not subscribe to it.**
4. So no bulk case (lead or member) exists in defence. `getCaseId(urn)` returns null and the API returns `CASE_NOT_FOUND`. This matches the CAD-1837 curl evidence (`{"error":{"errorCode":"CASE_NOT_FOUND"}}`).

The prosecutor CAAG query (`CpsCaseAccessQueryApi.java:195`) also resolves `caseId` through defence's `getCaseId`, so it would fail for bulk cases for the same reason.

## 4. Group model (progression team/civil-bulk)

- `ProsecutionCase.groupId`, `isGroupMember`, `isGroupMaster`. The lead is `isGroupMaster=true` and is also a member. Non-lead members are `isGroupMember=true, isGroupMaster=false` (`ProsecutionCaseQuery.java:284-297`, `GroupCaseConverter.java:37,44`).
- Creation: `InitiateCourtProceedingsForGroupCasesHandler.java:48-61` creates a `CaseAggregate` per case and raises `progression.event.prosecution-case-created` for each.
- The lead can change (`GroupCaseAggregate.java:60-72`):
  - `CaseRemovedFromGroupCases` carries `newGroupMaster` (full `ProsecutionCase`) when the removed case was the master. Progression republishes the payload as-is (`CaseRemovedFromGroupCasesProcessor.java:24-31`). Defence's schema already declares `newGroupMaster` (`public.progression.case-removed-from-group-cases.json:15`), but the handler ignores it.
  - `GroupCreatedFromMovedCases` (CAD-2009, team/civil-bulk): the public `public.progression.group-created-from-moved-cases` carries `groupId, leadCaseId, leadDefendantName, caseIds` and no full case.
- Queries available: `/prosecutioncases/group/{groupId}` → `progression.query.group-cases` (has `leadCase{caseId, caseUrn,…}`), `progression.query.mastercase-details`, `progression.query.group-member-cases`. Defence event-processor `ProgressionService.getProsecutionCaseByCaseId` already exists (used for BDF).

## 5. Defence group awareness today

- `DefenceCase.isGroupMember` exists (liquibase `042-add-is-group-member-column-to-defence-case.xml`). There's no `isGroupMaster` or `groupId` column.
- `case-details.json` schema already has `groupId`, `isGroupMember`, `isGroupMaster`. `ProsecutionCaseConverter.java:35-40` maps only `isCivil` and `isGroupMember`.
- Defence-user search paths: civil searches that pass `isGroupMember` filter it (`DefenceQueryService.java:98-140`, `DefenceClientRepository` queries at :95-150). The **URN-based** and non-civil-flag queries (`findDefenceClientByCriteria…` at `DefenceClientRepository.java:17-37`, :58) **do not filter `isGroupMember`**. Once a lead exists in defence, a defence user could find the lead's defendant by name + DOB + URN unless these are filtered.

## 6. Consumers of `public.progression.prosecution-case-created`

These are the subscriptions-descriptor matches in the local fleet: `cpp-context-defence`, `cpp-context-prosecution-casefile`, `cpp-context-prosecution-casefile-dlrm`. Publishing the existing event for the lead would therefore also reach PCF and PCF-DLRM. Their reaction to a group case has not been analysed. This is why the spec prefers a new, defence-targeted public event.

## 7. Access / permissions

- Non-CPS org match: `UsersGroupQueryService.validateNonCPSUserOrg`. The user must be in group "Non CPS Prosecutors" with `prosecutingAuthority` equal to the case prosecutor's short name. The case prosecutor is resolved by `ProgressionService.getProsecutorOrProsecutionCaseAuthorityID` (admin request) and reference data.
- Progression already grants "Non CPS Prosecutors" add/upload court document (`command-add-court-document.drl:22`, `command-upload-court-document.drl:11`).
- Bulk upload gating: `BULK_CASE` GrantAccess and patches `feature-CAD-1536-bulk-case-permission` and `feature-CAD-1844-bulk-complaints-lists` (cp-meta-arch `changes/2026-11-civil-cases/current-state.md:316-329`).

## 8. Not verified (carry into test)

- The prosecutor on a civil bulk lead resolves in reference data with a `shortName` matching the LA user's `prosecutingAuthority`.
- The bulk lead URN is in `prosecutionCaseIdentifier.caseURN` or `prosecutionAuthorityReference`. The defence converter falls back between them (`ProsecutionCaseConverter.java:25-30`).
- The prosecutor CAAG (`removeUnAuthorisedDataForProsecutor`, the timeline, and `getAssociatedOrganisation` per defendant) renders for a civil group lead.
- Document upload from the CAAG as a non-CPS user, end to end.

## 9. Knowledge-base gaps found

- cp-meta-arch does not record that progression suppresses `public.progression.prosecution-case-created` for group cases, or that defence therefore holds no bulk cases. Candidate `registry/gaps.md` entry, or an addition to `changes/2026-11-civil-cases/current-state.md`.
- The knowledge-store graph (2026-11-10) predates CAD-2009 (`group-created-from-moved-cases`).

## 10. D1 options analysis (2026-12-16; code-read, not run)

Refs: `cpp-context-progression` team/civil-bulk @ 6727985e56, `cpp-context-prosecution-casefile` @ 576857ad, `cpp-context-prosecution-casefile-dlrm` @ 12ca71c, `cpp-context-defence` team/civil-bulk.

**Facts established**
- The group suppression (`ProgressionEventProcessor.java:68`, `if (isNull(prosecutionCase.getGroupId()))`) dates from the initial migrated-source commit (27b2bf2ad4, 2025-12-17). The reason isn't recorded.
- `public.progression.prosecution-case-created` consumers: defence, PCF and PCF-DLRM.
  - PCF `handleProsecutionCaseCreated` → `accept-case` on the **caseId** stream. PCF keeps group cases on the **groupId** stream (`AcceptGroupCaseHandler` → `GroupProsecutionCaseFile.acceptGroupCases`). `ProsecutionCaseFile.acceptCase` only emits when `isProsecutionReceived()`, so for a lead it is most likely a no-op plus an extra progression query. This is unproven.
  - PCF-DLRM only acts when `migrationSourceSystem` is set, so it's a no-op for bulk.
- `public.progression.group-prosecution-cases-created {groupId}` is raised from `CourtProceedingsInitiatedProcessor`. The case events and `court-proceedings-initiated` are appended in the same command (`InitiateCourtProceedingsForGroupCasesHandler.java:58-59`). The progression viewstore is projected separately, so a defence query on that event can race the viewstore (option B). PCF's schema for this event has no `additionalProperties: false`, so an additive field is safe (option E).
- Progression makes every case searchable on creation, group cases included (`ProsecutionCaseEventListener.java:95-105` → `makeSearchable`). `progression.query.case-exist-by-caseurn` returns `{caseId}` from the first search row (`ProsecutionCaseQuery.java:714-729`). Its access rule allows "System Users" (`query-access-control.drl:231`).
- `progression.query.prosecutioncase` returns the stored `ProsecutionCase` payload, which includes `groupId`, `isGroupMember` and `isGroupMaster` (`ProsecutionCaseQuery.java:299+`).
- Defence's shared `defence-external-query-service` `ProgressionService` already makes admin requests to progression, from both the query API and the view. The prosecutor org match already calls progression at search time.
- Prosecutor URN resolution points: `DefenceQueryView.java:367` (assignment), `CpsCaseAccessQueryApi.java:195` and `CpsCaseAccessQueryView.java:313` (CAAG). All go through `DefenceQueryService.getCaseId(urn)` → `defence_case`.

**Options**

| | Mechanism | Repos | D2 work | D3 work | Est. |
|---|---|---|---|---|---|
| A | Unsuppress the existing event for the lead | progression, defence (+ PCF check) | yes | yes | ~6d |
| B | Defence subscribes to `group-prosecution-cases-created`, then queries | defence | yes | yes | ~6.5d + race handling |
| C | New `group-master-case-created` | progression, defence | yes | yes | ~9.25d |
| **D** | **Prosecutor-only URN fallback to progression; accept group master only; store nothing** | **defence** | **none** | **none (by construction)** | **~3.5–4d** |
| E | Additive `leadProsecutionCase` on `group-prosecution-cases-created` | progression, defence | yes | yes | ~8.5d |
| F | Private event, or UI → progression directly | — | — | — | rejected |

**Decision**: D (user, 2026-12-16). The duplicate-URN point (`case-exist-by-caseurn` returns the first row) was closed by the user on 2026-12-16: a bulk lead URN is never shared with another case (spec FR7, plan DF1).

## 11. Advocate assignment journey vs option D (2026-12-16; code-read, not run)

Refs: `cpp-context-defence` team/civil-bulk, `cpp-ui-defence` main, `cpp-ui-home` main, cp-meta-arch `capabilities/give-defence-and-advocates-access/how-it-works.md` (§ "CPS assignment is the prosecution route").

**Who can assign**: `defence.command.advocate.assign-case`, `…remove-case-assignment` and `…assign-case-by-hearing-listing` are granted to `CPS` **and** `Non CPS Prosecutors` (`command-grant-case-access.drl`). The primed non-CPS role carries the assign-by-URN and assign-by-hearing-date permissions. So an LA prosecutor can instruct an advocate.

**Journey as built**

| Step | Where | Resolves the case via |
|---|---|---|
| Home "Assign a case" (`defence-assignCase` → `/defence/assign-case`) → `FindCaseContainer` → `findCpsCase({urn})` | `cpp-ui-home` `user-service-feature-url.pipe.ts`; `cpp-ui-defence` `find-case.container.ts:42` | `defence.query.case-for-prosecutor-assignment`, **the same query as find-non-cps-case** |
| On success (not `isNonCps`, not advocate) → `/assign-case/grant-access/{caseId}` | `assign-case-cps.effects.ts:70-72` | — |
| Grant-access guard: `defence.query.case-cps-assignees` by caseId, plus the case details | `grant-access.guard.ts` | caseId (no `defence_case` lookup) |
| Submit → `defence.command.advocate.assign-case` `{caseIds, assigneeEmailId}` | `defence.service.ts:251-263` | — |
| Command API enrich: `progressionService.getProsecutionCaseAuthority(caseId)`, then org match `validateNonCPSUserOrg`, then `isAssigneeDefendingTheCase` | `CaseAccessCommandApi.java:157-205` | **progression by caseId**, not `defence_case` |
| Handler → `Advocate` aggregate (stream = assignee userId) → `assignCase` events | `CaseAccessCommandHandler.java:64-97` | — |
| Listener → `prosecution_organisation_access` / `prosecution_advocate_access` keyed by `case_id` | `ProsecutionAdvocateAccessEventListener.java` | No FK to `defence_case` (FKs only to `assignment_user_details` and between the two access tables) |
| Advocate: Home "advocate access" → `find-advocate-case` → `findCpsCase({urn, advocate:true})` → `advocate.query.role-in-case` | `find-advocate-case.container.ts:42`, `defence.service.ts:230-240` | `CpsCaseAccessQueryView.findAdvocatesRoleInCase:232-238` → **`defenceQueryService.getCaseId(urn)` → `defence_case`** |
| Advocate CAAG `advocate.query.prosecutioncase-prosecutor-caag` → `isNotInAdvocateRole` → role-in-case by URN | `CpsCaseAccessQueryApi.java:191-201, 395-407` | `defence_case` (via role-in-case), plus the URN → caseId resolution at :195 |

**Effect of option D as currently specified (FR1/FR2)**
- The fallback sits in `case-for-prosecutor-assignment`, which the "Assign a case" screen shares. So an org-matched LA prosecutor **can** reach grant-access for a bulk lead and assign an advocate. The command succeeds, because it validates through progression by caseId, and the access rows are written keyed by the lead's caseId.
- The assigned advocate then searches the lead URN. `role-in-case` resolves the URN through `defence_case` and gets null. `getAdvocateRole(caseId=null)` finds no prosecuting assignment, so the advocate sees "Case not found". The advocate CAAG fails the same way.
- Result: **a half-working journey.** The prosecutor sees "access granted", but the advocate cannot open the case. Decision D7 in the spec resolves this.
- Assign-by-hearing (`assign-case-by-hearing-listing`) selects cases from a hearing list by caseId. It doesn't use `case-for-prosecutor-assignment`, so it may already let a bulk lead be selected. Not traced further; verify in U1/QA.
- Lead change: an assignment is keyed to the lead's caseId at the time of assignment. If that case leaves the group, it becomes an individual case registered in defence and the assignment stays with it. The new lead has no assignment.
- Decision #4 (no defence access to bulk) is about **defence** users. A prosecution advocate instructed by the prosecutor is prosecution-side, so the decision doesn't cover this case. It's a scope question for the BA (D7).
