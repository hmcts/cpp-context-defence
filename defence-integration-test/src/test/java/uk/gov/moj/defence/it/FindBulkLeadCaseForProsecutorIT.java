package uk.gov.moj.defence.it;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.jayway.jsonpath.matchers.JsonPathMatchers.isJson;
import static com.jayway.jsonpath.matchers.JsonPathMatchers.withJsonPath;
import static java.lang.String.format;
import static java.util.UUID.randomUUID;
import static javax.ws.rs.core.Response.Status.FORBIDDEN;
import static javax.ws.rs.core.Response.Status.NOT_FOUND;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static uk.gov.justice.services.common.http.HeaderConstants.USER_ID;
import static uk.gov.justice.services.messaging.JsonObjects.createArrayBuilder;
import static uk.gov.justice.services.messaging.JsonObjects.createObjectBuilder;
import static uk.gov.justice.services.test.utils.core.http.RequestParamsBuilder.requestParams;
import static uk.gov.justice.services.test.utils.core.http.RestPoller.poll;
import static uk.gov.justice.services.test.utils.core.matchers.ResponseStatusMatcher.status;
import static uk.gov.moj.defence.helper.CaseAssignmentHelper.assignCaseToAdvocate;
import static uk.gov.moj.defence.helper.CaseAssignmentHelper.removeCaseAssignmentForAdvocate;
import static uk.gov.moj.defence.helper.PostgresDataSourceProvider.getPostgresDataSource;
import static uk.gov.moj.defence.stub.ReferenceDataStub.stubQueryProsecutorDataForNonCps;
import static uk.gov.moj.defence.util.AccessControlStub.stubAccessControl;
import static uk.gov.moj.defence.util.AccessControlStub.stubAccessControlForLoggedInUser;
import static uk.gov.moj.defence.util.AccessControlStub.stubAccessControlNonCps;
import static uk.gov.moj.defence.util.RestHelper.TIMEOUT;
import static uk.gov.moj.defence.util.RestHelper.getReadUrl;
import static uk.gov.moj.defence.util.RestHelper.pollForResponse;
import static uk.gov.moj.defence.util.RestQueryUtil.queryDefenceCase;
import static uk.gov.moj.defence.util.UsersGroupStub.stubGetOrganisationDetails;
import static uk.gov.moj.defence.util.UsersGroupStub.stubGetOrganisationDetailsForUser;
import static uk.gov.moj.defence.util.UsersGroupStub.stubGetOrganisationQuery;
import static uk.gov.moj.defence.util.UsersGroupStub.stubUsersGroupsSearchUsersForEmail;
import static uk.gov.moj.defence.util.UsersGroupStub.stubUsersGroupsSearchUsersForUserId;
import static uk.gov.moj.defence.util.WiremockHelper.resetWiremock;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.json.JsonObject;
import javax.ws.rs.core.Response.Status;

import org.apache.commons.dbutils.QueryRunner;
import org.apache.commons.dbutils.handlers.ScalarHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * CAD-1943: a non-CPS (Local Authority) prosecutor finds the lead case of a civil bulk group by
 * URN, and a prosecution advocate they assign can open it. Defence holds no bulk group cases, so
 * the lead is resolved on demand from progression (stubbed here) and nothing is stored about it.
 */
public class FindBulkLeadCaseForProsecutorIT {

    private static final String PROGRESSION_SEARCH_PATH = "/progression-service/query/api/rest/progression/search";
    private static final String PROGRESSION_PROSECUTION_CASE_PATH = "/progression-service/query/api/rest/progression/prosecutioncases/%s";
    private static final String CASE_EXISTS_BY_URN_MEDIA_TYPE = "application/vnd.progression.query.case-exists-by-caseurn+json";
    private static final String PROSECUTION_CASE_MEDIA_TYPE = "application/vnd.progression.query.prosecutioncase+json";
    private static final String ROLE_IN_CASE_MEDIA_TYPE = "application/vnd.advocate.query.role-in-case+json";
    private static final String PROSECUTOR_CAAG_MEDIA_TYPE = "application/vnd.advocate.query.prosecutioncase-prosecutor-caag+json";
    private static final String NON_CPS_PROSECUTORS = "Non CPS Prosecutors";
    private static final String ADVOCATES = "Advocates";
    private static final String ADVOCATE_EMAIL = "bulk-lead-advocate@hmcts.net";
    private static final String USER_FOR_EXISTING_EMAIL = "stub-data/usersgroup-service/user-for-exist-email.json";

    private UUID prosecutorUserId;
    private UUID advocateUserId;
    private UUID advocateOrganisationId;
    private UUID groupId;
    private UUID leadCaseId;
    private UUID memberCaseId;
    private String leadUrn;
    private String memberUrn;

    @BeforeEach
    public void setUp() {
        prosecutorUserId = randomUUID();
        advocateUserId = randomUUID();
        advocateOrganisationId = randomUUID();
        groupId = randomUUID();
        leadCaseId = randomUUID();
        memberCaseId = randomUUID();
        leadUrn = uniqueUrn();
        memberUrn = uniqueUrn();

        resetWiremock();
        // logged-in user is a DVLA "Non CPS Prosecutors" user; the case prosecutor is DVLA
        stubAccessControl(true, prosecutorUserId, NON_CPS_PROSECUTORS);
        stubAccessControlNonCps(true, prosecutorUserId, NON_CPS_PROSECUTORS);
        stubQueryProsecutorDataForNonCps(false, false);

        stubProgressionCaseExistsByUrn(leadUrn, leadCaseId);
        stubProgressionCaseExistsByUrn(memberUrn, memberCaseId);
        stubProgressionProsecutionCase(leadCaseId, true);
        stubProgressionProsecutionCase(memberCaseId, false);
    }

    @Test
    public void shouldFindBulkLeadCaseForOrganisationMatchedNonCpsProsecutor() throws SQLException {
        queryDefenceCase(format("/case/%s", leadUrn), prosecutorUserId, List.of(
                withJsonPath("$.caseId", is(leadCaseId.toString())),
                withJsonPath("$.caseURN", is(leadUrn))));

        assertNothingStoredInDefenceForCase(leadCaseId);
    }

    @Test
    public void shouldFindBulkLeadCaseWhenUrnEnteredInLowerCase() {
        assertThat(queryDefenceCase(format("/case/%s", leadUrn.toLowerCase()), prosecutorUserId, List.of(
                withJsonPath("$.caseId", is(leadCaseId.toString())))), isJson(withJsonPath("$.caseId", is(leadCaseId.toString()))));
    }

    @Test
    public void shouldReturnOrganisationNotProsecutingAuthorityForProsecutorOfAnotherOrganisation() {
        stubAccessControlForLoggedInUser(true, prosecutorUserId, "OTHERLA", NON_CPS_PROSECUTORS);

        assertThat(queryDefenceCase(format("/case/%s", leadUrn), prosecutorUserId, List.of(
                withJsonPath("$.error.errorCode", is("ORGANISATION_NOT_PROSECUTING_AUTHORITY")))), isJson(withJsonPath("$.error.errorCode", is("ORGANISATION_NOT_PROSECUTING_AUTHORITY"))));
    }

    @Test
    public void shouldReturnCaseNotFoundForBulkMemberCaseUrn() throws SQLException {
        assertThat(queryDefenceCase(format("/case/%s", memberUrn), prosecutorUserId, List.of(
                withJsonPath("$.error.errorCode", is("CASE_NOT_FOUND")))), isJson(withJsonPath("$.error.errorCode", is("CASE_NOT_FOUND"))));

        assertNothingStoredInDefenceForCase(memberCaseId);
    }

    @Test
    public void shouldReturnCaseNotFoundForUrnUnknownToDefenceAndProgression() {
        final String unknownUrn = uniqueUrn();
        stubFor(get(urlPathEqualTo(PROGRESSION_SEARCH_PATH))
                .withQueryParam("caseUrn", equalTo(unknownUrn))
                .willReturn(jsonResponse(CASE_EXISTS_BY_URN_MEDIA_TYPE, createObjectBuilder().build())));

        assertThat(queryDefenceCase(format("/case/%s", unknownUrn), prosecutorUserId, List.of(
                withJsonPath("$.error.errorCode", is("CASE_NOT_FOUND")))), isJson(withJsonPath("$.error.errorCode", is("CASE_NOT_FOUND"))));
    }

    @Test
    public void shouldFindNewLeadCaseAndNotFormerLeadAfterLeadIsDemotedToMember() {
        // another case becomes the lead and the former lead stays in the group as a member
        final UUID newLeadCaseId = randomUUID();
        final String newLeadUrn = uniqueUrn();
        stubProgressionCaseExistsByUrn(newLeadUrn, newLeadCaseId);
        stubProgressionProsecutionCase(newLeadCaseId, true);
        stubProgressionProsecutionCase(leadCaseId, false);

        assertThat(queryDefenceCase(format("/case/%s", newLeadUrn), prosecutorUserId, List.of(
                withJsonPath("$.caseId", is(newLeadCaseId.toString())))), isJson(withJsonPath("$.caseId", is(newLeadCaseId.toString()))));
        assertThat(queryDefenceCase(format("/case/%s", leadUrn), prosecutorUserId, List.of(
                withJsonPath("$.error.errorCode", is("CASE_NOT_FOUND")))), isJson(withJsonPath("$.error.errorCode", is("CASE_NOT_FOUND"))));
    }

    @Test
    public void shouldLetAssignedProsecutionAdvocateOpenBulkLeadCaseUntilAssignmentIsRemoved() throws SQLException {
        stubAssignmentParticipants();

        // prosecutor finds the lead on "Assign a case" and assigns an advocate to it
        assertThat(queryDefenceCase(format("/case/%s", leadUrn), prosecutorUserId, List.of(
                withJsonPath("$.caseId", is(leadCaseId.toString())))), isJson(withJsonPath("$.caseId", is(leadCaseId.toString()))));
        assignCaseToAdvocate(createObjectBuilder()
                .add("assigneeEmailId", ADVOCATE_EMAIL)
                .add("assignorId", prosecutorUserId.toString())
                .add("assignorOrganisationId", randomUUID().toString())
                .add("caseIds", createArrayBuilder().add(leadCaseId.toString()))
                .build().toString(), prosecutorUserId.toString());

        // the advocate finds the lead by URN and is recognised as prosecuting it
        pollForResponse(format("/case/%s", leadUrn), ROLE_IN_CASE_MEDIA_TYPE, advocateUserId.toString(), List.of(
                withJsonPath("$.isAdvocateDefendingOrProsecuting", is("prosecuting")),
                withJsonPath("$.authorizedDefendantIds.size()", is(0))));

        // only the assignment is stored; still no case or defendant data for the bulk lead
        assertNothingStoredInDefenceForCase(leadCaseId);

        // once access is removed the advocate can no longer find the case
        removeCaseAssignmentForAdvocate(createObjectBuilder()
                .add("caseId", leadCaseId.toString())
                .add("assigneeUserId", advocateUserId.toString())
                .build().toString(), prosecutorUserId.toString());
        pollForNotFound(format("/case/%s", leadUrn), ROLE_IN_CASE_MEDIA_TYPE, advocateUserId);
    }

    @Test
    public void shouldGiveDefenceUserSameOutcomeForBulkLeadCaseAsForUnknownCase() {
        final UUID defenceUserId = randomUUID();
        stubAccessControl(true, defenceUserId, "Defence Lawyers");
        // the logged-in-user groups stub is shared, so replace the prosecutor's groups from setUp
        stubAccessControlForLoggedInUser(true, defenceUserId, "", "Defence Lawyers");
        stubGetOrganisationDetailsForUser(defenceUserId, randomUUID());
        final String unknownUrn = uniqueUrn();
        stubFor(get(urlPathEqualTo(PROGRESSION_SEARCH_PATH))
                .withQueryParam("caseUrn", equalTo(unknownUrn))
                .willReturn(jsonResponse(CASE_EXISTS_BY_URN_MEDIA_TYPE, createObjectBuilder().build())));

        // D3: a defence user must not learn that the bulk lead exists or who prosecutes it
        for (final String urn : List.of(unknownUrn, leadUrn)) {
            assertThat(queryDefenceCase(format("/case/%s", urn), defenceUserId, List.of(
                    withJsonPath("$.error.errorCode", is("CASE_NOT_FOUND")))), isJson(withJsonPath("$.error.errorCode", is("CASE_NOT_FOUND"))));
            pollForStatus(format("/case/%s", urn), ROLE_IN_CASE_MEDIA_TYPE, defenceUserId, NOT_FOUND);
            pollForStatus(format("/case/%s", urn), PROSECUTOR_CAAG_MEDIA_TYPE, defenceUserId, FORBIDDEN);
        }
    }

    private void stubAssignmentParticipants() {
        stubAccessControl(true, advocateUserId, ADVOCATES);
        stubUsersGroupsSearchUsersForEmail(advocateUserId.toString(), ADVOCATE_EMAIL, USER_FOR_EXISTING_EMAIL);
        stubUsersGroupsSearchUsersForUserId(prosecutorUserId.toString(), USER_FOR_EXISTING_EMAIL);
        stubGetOrganisationQuery(prosecutorUserId.toString(), randomUUID().toString(), "DVLA");
        stubGetOrganisationDetailsForUser(advocateUserId, advocateOrganisationId);
        stubGetOrganisationDetails(advocateOrganisationId.toString(), "Bulk Lead Chambers");
    }

    private void stubProgressionCaseExistsByUrn(final String urn, final UUID caseId) {
        stubFor(get(urlPathEqualTo(PROGRESSION_SEARCH_PATH))
                .withQueryParam("caseUrn", equalTo(urn))
                .willReturn(jsonResponse(CASE_EXISTS_BY_URN_MEDIA_TYPE,
                        createObjectBuilder().add("caseId", caseId.toString()).build())));
    }

    private void stubProgressionProsecutionCase(final UUID caseId, final boolean isGroupMaster) {
        final JsonObject prosecutionCase = createObjectBuilder()
                .add("prosecutionCase", createObjectBuilder()
                        .add("id", caseId.toString())
                        .add("groupId", groupId.toString())
                        .add("isGroupMember", true)
                        .add("isGroupMaster", isGroupMaster)
                        .add("isCivil", true)
                        .add("prosecutionCaseIdentifier", createObjectBuilder()
                                .add("prosecutionAuthorityId", randomUUID().toString())
                                .add("prosecutionAuthorityCode", "DVLA")))
                .build();
        stubFor(get(urlPathEqualTo(format(PROGRESSION_PROSECUTION_CASE_PATH, caseId)))
                .willReturn(jsonResponse(PROSECUTION_CASE_MEDIA_TYPE, prosecutionCase)));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder jsonResponse(final String mediaType, final JsonObject body) {
        return aResponse().withStatus(200)
                .withHeader("CPPID", randomUUID().toString())
                .withHeader("Content-Type", mediaType)
                .withBody(body.toString());
    }

    private static void pollForNotFound(final String path, final String mediaType, final UUID userId) {
        pollForStatus(path, mediaType, userId, NOT_FOUND);
    }

    private static void pollForStatus(final String path, final String mediaType, final UUID userId, final Status expectedStatus) {
        poll(requestParams(getReadUrl(path), mediaType).withHeader(USER_ID, userId.toString()))
                .pollInterval(1, TimeUnit.SECONDS)
                .timeout(TIMEOUT, TimeUnit.SECONDS)
                .until(status().is(expectedStatus));
    }

    private static void assertNothingStoredInDefenceForCase(final UUID caseId) throws SQLException {
        final QueryRunner queryRunner = new QueryRunner(getPostgresDataSource());
        final Long defenceCaseRows = queryRunner.query("SELECT count(*) FROM defence_case WHERE id = ?", new ScalarHandler<>(), caseId);
        final Long defenceClientRows = queryRunner.query("SELECT count(*) FROM defence_client WHERE case_id = ?", new ScalarHandler<>(), caseId);
        assertThat("defence_case rows for bulk case " + caseId, defenceCaseRows, is(0L));
        assertThat("defence_client rows for bulk case " + caseId, defenceClientRows, is(0L));
    }

    private static String uniqueUrn() {
        return ("BLK" + randomUUID().toString().replace("-", "").substring(0, 8)).toUpperCase();
    }
}
