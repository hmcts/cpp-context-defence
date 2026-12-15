# Implementation Plan: CAD-1943 (prosecutor finds the civil bulk lead case)

**Spec**: [spec.md](spec.md). **Research**: [research.md](research.md).
**Decided (2026-12-15)**: D3 = block defence, shown as not found. D4 = no backfill. D5 = no member cases in defence. D6 = org match applies.
**Still assumed**: D1 = C (new event), D2 = yes (keep lead current). Rework if either changes.
**Task IDs**: progression P*, defence DF*, UI U*, test T*. D1–D6 always mean spec decisions.
**Order**: progression first (new public contract), then defence, then tests and E2E. Use TDD: write the failing tests first in each task.

---

## 1. Progression — `cpp-context-progression` @ `team/civil-bulk`

| # | Task | Files | Est. |
|---|---|---|---|
| P1 | Raise `public.progression.group-master-case-created` from the `progression.event.prosecution-case-created` handler when `groupId != null && TRUE.equals(isGroupMaster)`. Same payload as the existing event | `progression-event-processor/.../event/ProgressionEventProcessor.java` (~L68) | 0.5d |
| P2 | Declare the event and its schema (copy of the `prosecution-case-created` schema) | `progression-event-processor/src/yaml/public-publications-descriptor.yaml`, `src/yaml/json/schema/public.progression.group-master-case-created.json` | 0.25d |
| P3 | Unit tests: lead → new event raised and the old one still suppressed; member → nothing; non-group → unchanged | `ProgressionEventProcessorTest` | 0.5d |
| P4 | IT: initiate group cases → assert the new public event for the lead only | progression IT (existing group-cases IT) | 0.5d |

## 2. Defence — `cpp-context-defence` @ `team/bulk`

| # | Task | Files | Est. |
|---|---|---|---|
| DF1 | Liquibase `043-add-group-master-and-group-id-to-defence-case.xml` (`is_group_master boolean not null default false`, `group_id uuid null`) | `defence-viewstore/defence-viewstore-liquibase/.../` | 0.25d |
| DF2 | Entity and constructor: `DefenceCase.isGroupMaster` and `groupId` | `DefenceCase.java` | 0.25d |
| DF3 | Carry `isGroupMaster` and `groupId`: converter, command schema, aggregate `receiveDetails`, `ProsecutionCaseReceived` event schema, listener | `ProsecutionCaseConverter.java`, `CaseDefenceClientMapCommandHandler.java`, `CaseDefenceClientMap.java`, event json schemas, `CaseEventListener.java` | 1d |
| DF4 | Subscribe to `public.progression.group-master-case-created` and handle it as `prosecution-case-created` | `subscriptions-descriptor.yaml`, schema, `DefenceClientMapEventProcessor.java` | 0.5d |
| DF5 | Handle `newGroupMaster` in `case-removed-from-group-cases` (send receive-details for it too) | `DefenceClientMapEventProcessor.handleCaseRemovedFromGroupCases` | 0.5d |
| DF6 | Subscribe to `public.progression.group-created-from-moved-cases`: `getProsecutionCaseByCaseId(leadCaseId)` → receive-details (CAD-2009 dependency) | `subscriptions-descriptor.yaml`, schema, processor, `ProgressionService` (event) | 0.75d |
| DF7 | `findCaseForProsecutorAssignment` and the prosecutor CAAG: a group case that isn't the master gives `CASE_NOT_FOUND`. The existing org match stays unchanged for the lead (D6) | `DefenceQueryService.getCaseId` / `DefenceQueryView.java:368`, `CpsCaseAccessQueryApi.java:195` | 0.5d |
| DF8 | D3 (spec §5.2): do not send defendants for a group master, so no `defence_client` rows exist and every defendant-based defence search misses the lead. Defence-user lookups that read `defence_case` only (by URN or case id) treat `is_group_member = true` as an unknown case. In the listener, clear `is_group_master` on other rows with the same `group_id` | `ProsecutionCaseConverter.java`, `DefenceClientMapEventProcessor.java`, `CaseEventListener.java`, `DefenceQueryService.java`, `DefenceCaseRepository.java` | 0.75d |
| DF9 | Unit tests for DF2–DF8 | matching `*Test` classes | 1d |
| DF10 | IT: publish the lead event → prosecutor finds the lead URN (success); member URN → `CASE_NOT_FOUND`, and no `defence_case` row for members; wrong org → `ORGANISATION_NOT_PROSECUTING_AUTHORITY`; defence-user search or lookup → identical to an unknown case; new master after removal → found | `defence-integration-test` (new `FindBulkLeadCaseForProsecutorIT`) | 1.5d |

## 3. UI — no planned change

| # | Task | Est. |
|---|---|---|
| U1 | Verify in STE that `cpp-ui-defence` `case-at-a-glance-cps` renders a civil group lead: timeline, `getAssociatedOrganisation` per defendant, document upload. Raise a follow-up only if it breaks | 0.5d |

## 4. Test and E2E

| # | Task | Est. |
|---|---|---|
| T1 | Add AC1–AC7 to the CAD-1877/CAD-2038 E2E pack (QA: RQA-17652). Include the org-match check (D6, AC3) and the "bulk case move" lead change | QA |
| T2 | Regression: single civil and crime cases through find-non-cps-case and defence associate | QA |

## 5. Knowledge base (flywheel)

- cp-meta-arch: record the group-case suppression and the new event in `changes/2026-11-civil-cases/current-state.md` (or `registry/gaps.md`) and in the defence component contracts. Do this after merge, with user approval.

## 6. Estimate summary

| Area | Dev days |
|---|---|
| Progression (P1–P4) | ~1.75 |
| Defence (DF1–DF10) | ~7 |
| UI verification (U1) | ~0.5 |
| **Total dev** | **~9.25 days (≈ 2 weeks for one developer)**, plus QA E2E and review/CI |

Reductions: D2 = no drops DF5–DF6 (−1.25d). D1 = A drops DF4 but adds analysis of the PCF and PCF-DLRM impact. D4 = no backfill adds no work.

## 7. Delivery sequence

1. Confirm D1 and D2 with Danny, Supriya and Matthew (comment on CAD-1943).
2. Progression PR to `team/civil-bulk` (P1–P4).
3. Push the defence `team/bulk` branch, then the PR (D1–D10). Its IT stubs the new public event, so it doesn't block on the progression deploy.
4. Deploy both to STE, then run U1 and T1/T2.
5. Retest CAD-1837 scenario and close it.
