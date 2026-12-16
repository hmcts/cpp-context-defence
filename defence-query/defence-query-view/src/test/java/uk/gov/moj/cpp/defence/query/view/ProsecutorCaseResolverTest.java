package uk.gov.moj.cpp.defence.query.view;

import static java.util.UUID.randomUUID;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static uk.gov.justice.services.messaging.JsonObjects.createObjectBuilder;
import static uk.gov.justice.services.test.utils.core.messaging.MetadataBuilderFactory.metadataWithRandomUUID;
import static uk.gov.justice.services.test.utils.core.messaging.MetadataBuilderFactory.metadataWithRandomUUIDAndName;

import uk.gov.justice.services.messaging.Metadata;
import uk.gov.moj.cpp.defence.service.ProgressionService;
import uk.gov.moj.cpp.defence.service.ResolvedCase;
import uk.gov.moj.cpp.defence.service.UsersGroupQueryService;

import java.util.Optional;
import java.util.UUID;

import javax.json.JsonObject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
public class ProsecutorCaseResolverTest {

    private static final String URN = "LEADURN01";

    private final UUID userId = randomUUID();
    private final Metadata metadata = metadataWithRandomUUIDAndName().withUserId(userId.toString()).build();
    private final JsonObject userGroups = createObjectBuilder().build();
    private final UUID leadCaseId = randomUUID();
    private final ResolvedCase groupMasterCase = ResolvedCase.fromProgression(leadCaseId,
            createObjectBuilder().add("prosecutionCase", createObjectBuilder().add("id", leadCaseId.toString())).build());

    @Mock
    private DefenceQueryService defenceQueryService;

    @Mock
    private ProgressionService progressionService;

    @Mock
    private UsersGroupQueryService usersGroupQueryService;

    @InjectMocks
    private ProsecutorCaseResolver prosecutorCaseResolver;

    @Test
    public void shouldReturnCaseFromDefenceViewstoreWithoutCallingProgressionForProsecution() {
        final UUID caseId = randomUUID();
        when(defenceQueryService.getCaseId(URN)).thenReturn(caseId);

        final Optional<ResolvedCase> resolvedCase = prosecutorCaseResolver.resolveCaseForProsecution(metadata, URN);

        assertThat(resolvedCase.map(ResolvedCase::getCaseId), is(Optional.of(caseId)));
        assertThat(resolvedCase.flatMap(ResolvedCase::getProsecutionCaseResponse), is(Optional.empty()));
        verifyNoInteractions(progressionService, usersGroupQueryService);
    }

    @Test
    public void shouldFallBackToProgressionGroupMasterForProsecutionKeepingTheFetchedCase() {
        when(progressionService.findGroupMasterCaseByUrn(metadata, URN)).thenReturn(Optional.of(groupMasterCase));

        assertThat(prosecutorCaseResolver.resolveCaseForProsecution(metadata, URN), is(Optional.of(groupMasterCase)));
        verifyNoInteractions(usersGroupQueryService);
    }

    @Test
    public void shouldReturnOnlyTheCaseIdForProsecutionWhenAskedForTheId() {
        when(progressionService.findGroupMasterCaseByUrn(metadata, URN)).thenReturn(Optional.of(groupMasterCase));

        assertThat(prosecutorCaseResolver.resolveCaseIdForProsecution(metadata, URN), is(leadCaseId));
    }

    @Test
    public void shouldReturnNothingForProsecutionWhenNeitherDefenceNorProgressionKnowTheGroupMaster() {
        when(progressionService.findGroupMasterCaseByUrn(metadata, URN)).thenReturn(Optional.empty());

        assertThat(prosecutorCaseResolver.resolveCaseForProsecution(metadata, URN), is(Optional.empty()));
        assertThat(prosecutorCaseResolver.resolveCaseIdForProsecution(metadata, URN), is(nullValue()));
    }

    @Test
    public void shouldReturnCaseFromDefenceViewstoreWithoutCheckingGroupsForNonCpsProsecutor() {
        final UUID caseId = randomUUID();
        when(defenceQueryService.getCaseId(URN)).thenReturn(caseId);

        assertThat(prosecutorCaseResolver.resolveCaseForNonCpsProsecutor(metadata, URN).map(ResolvedCase::getCaseId), is(Optional.of(caseId)));
        verifyNoInteractions(progressionService, usersGroupQueryService);
    }

    @Test
    public void shouldFallBackToProgressionGroupMasterForNonCpsProsecutor() {
        when(usersGroupQueryService.getUserGroups(metadata, userId)).thenReturn(userGroups);
        when(usersGroupQueryService.isNonCpsUserGroup(userGroups, "Non CPS Prosecutors")).thenReturn(true);
        when(progressionService.findGroupMasterCaseByUrn(metadata, URN)).thenReturn(Optional.of(groupMasterCase));

        assertThat(prosecutorCaseResolver.resolveCaseForNonCpsProsecutor(metadata, URN), is(Optional.of(groupMasterCase)));
    }

    @Test
    public void shouldNotFallBackToProgressionForUserOutsideNonCpsProsecutorsGroup() {
        when(usersGroupQueryService.getUserGroups(metadata, userId)).thenReturn(userGroups);
        when(usersGroupQueryService.isNonCpsUserGroup(userGroups, "Non CPS Prosecutors")).thenReturn(false);

        assertThat(prosecutorCaseResolver.resolveCaseForNonCpsProsecutor(metadata, URN), is(Optional.empty()));
        verifyNoInteractions(progressionService);
    }

    @Test
    public void shouldNotFallBackToProgressionWhenUserGroupsCannotBeRead() {
        when(usersGroupQueryService.getUserGroups(metadata, userId)).thenThrow(new IllegalStateException("usersgroups down"));

        assertThat(prosecutorCaseResolver.resolveCaseForNonCpsProsecutor(metadata, URN), is(Optional.empty()));
        verifyNoInteractions(progressionService);
    }

    @Test
    public void shouldNotFallBackToProgressionWhenThereIsNoLoggedInUser() {
        final Metadata noUserMetadata = metadataWithRandomUUID("defence.case-for-prosecutor-assignment").build();

        assertThat(prosecutorCaseResolver.resolveCaseForNonCpsProsecutor(noUserMetadata, URN), is(Optional.empty()));
        verifyNoInteractions(progressionService, usersGroupQueryService);
    }

    @Test
    public void shouldReturnNothingForBlankUrnWithoutAnyLookup() {
        for (final String urn : new String[]{null, "", "  "}) {
            assertThat(prosecutorCaseResolver.resolveCaseForProsecution(metadata, urn), is(Optional.empty()));
            assertThat(prosecutorCaseResolver.resolveCaseForNonCpsProsecutor(metadata, urn), is(Optional.empty()));
            assertThat(prosecutorCaseResolver.resolveCaseIdForProsecution(metadata, urn), is(nullValue()));
        }
        verifyNoInteractions(defenceQueryService, progressionService, usersGroupQueryService);
    }
}
