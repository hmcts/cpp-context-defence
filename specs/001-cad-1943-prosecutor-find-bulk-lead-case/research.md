# Research: CAD-1943 — Prosecutor "Find your case" for civil bulk (lead case)

**Date**: 2026-12-15
**Refs read**: `cpp-context-defence` origin/main (no `team/bulk` on remote; local `team/bulk` created from main for this spec), `cpp-context-progression` origin/team/civil-bulk, `cpp-ui-home` origin/team/civil-bulk, `cpp-ui-defence` origin/main. Knowledge base: `cp-meta-arch` (main), `cp-knowledge-store` graph (built 2026-11-10).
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
