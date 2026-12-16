package uk.gov.moj.cpp.defence.query.view;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.UUID.fromString;
import static org.apache.commons.lang3.StringUtils.isBlank;

import uk.gov.justice.services.messaging.Metadata;
import uk.gov.moj.cpp.defence.service.ProgressionService;
import uk.gov.moj.cpp.defence.service.ResolvedCase;
import uk.gov.moj.cpp.defence.service.UsersGroupQueryService;

import java.util.Optional;
import java.util.UUID;

import javax.inject.Inject;
import javax.json.JsonObject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves a case URN to a case id for the prosecution side of the platform only (CAD-1943).
 *
 * <p>The defence viewstore holds no civil bulk group cases, because progression does not publish
 * {@code public.progression.prosecution-case-created} for them. When the URN is not in the defence
 * viewstore these methods fall back to progression and accept only the group's lead (master)
 * case. Nothing is written to the defence viewstore.
 *
 * <p>Must not be used for defence-user lookups: defence users must get the same outcome for a bulk
 * case as for a case that does not exist.
 */
public class ProsecutorCaseResolver {

    static final String NON_CPS_PROSECUTORS = "Non CPS Prosecutors";

    private static final Logger LOGGER = LoggerFactory.getLogger(ProsecutorCaseResolver.class);

    @Inject
    private DefenceQueryService defenceQueryService;

    @Inject
    private ProgressionService progressionService;

    @Inject
    private UsersGroupQueryService usersGroupQueryService;

    /**
     * For the prosecutor "find your case" search, which every organisation group may call: the
     * progression fallback is used only when the logged-in user is in the "Non CPS Prosecutors"
     * group, so no other user can learn that a bulk case exists.
     *
     * @return the resolved case, or empty when the case is not found for this user.
     */
    public Optional<ResolvedCase> resolveCaseForNonCpsProsecutor(final Metadata metadata, final String urn) {
        if (isBlank(urn)) {
            return Optional.empty();
        }
        final UUID caseId = defenceQueryService.getCaseId(urn);
        if (nonNull(caseId)) {
            return Optional.of(ResolvedCase.fromDefence(caseId));
        }
        if (!isNonCpsProsecutor(metadata)) {
            return Optional.empty();
        }
        return findGroupMasterCase(metadata, urn);
    }

    /**
     * For lookups whose callers check prosecution access to the resolved case afterwards: the
     * prosecutor case at a glance and the advocate's role in a case. A user without prosecution
     * access to the bulk lead gets the same outcome as for a case that does not exist.
     *
     * @return the resolved case, or empty when the URN is neither in the defence viewstore nor the
     * lead case of a bulk group in progression.
     */
    public Optional<ResolvedCase> resolveCaseForProsecution(final Metadata metadata, final String urn) {
        if (isBlank(urn)) {
            return Optional.empty();
        }
        final UUID caseId = defenceQueryService.getCaseId(urn);
        if (nonNull(caseId)) {
            return Optional.of(ResolvedCase.fromDefence(caseId));
        }
        return findGroupMasterCase(metadata, urn);
    }

    /**
     * As {@link #resolveCaseForProsecution(Metadata, String)}, for callers that need only the id.
     *
     * @return the case id, or {@code null} when not found.
     */
    public UUID resolveCaseIdForProsecution(final Metadata metadata, final String urn) {
        return resolveCaseForProsecution(metadata, urn).map(ResolvedCase::getCaseId).orElse(null);
    }

    private Optional<ResolvedCase> findGroupMasterCase(final Metadata metadata, final String urn) {
        final Optional<ResolvedCase> groupMasterCase = progressionService.findGroupMasterCaseByUrn(metadata, urn);
        groupMasterCase.ifPresent(resolvedCase ->
                LOGGER.debug("Resolved urn {} to bulk group master case {} via progression", urn, resolvedCase.getCaseId()));
        return groupMasterCase;
    }

    private boolean isNonCpsProsecutor(final Metadata metadata) {
        if (metadata.userId().isEmpty()) {
            return false;
        }
        try {
            final UUID userId = fromString(metadata.userId().get());
            final JsonObject userGroups = usersGroupQueryService.getUserGroups(metadata, userId);
            return !isNull(userGroups) && Boolean.TRUE.equals(usersGroupQueryService.isNonCpsUserGroup(userGroups, NON_CPS_PROSECUTORS));
        } catch (final RuntimeException e) {
            LOGGER.warn("Unable to read user groups, not resolving bulk case: {}", e.getClass().getSimpleName());
            return false;
        }
    }
}
