package uk.gov.moj.cpp.defence.service;

import static com.google.common.collect.Lists.partition;
import static java.util.Objects.nonNull;
import static java.util.UUID.fromString;
import static java.util.stream.Collectors.toList;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static uk.gov.justice.services.messaging.JsonObjects.createObjectBuilder;
import static uk.gov.justice.services.core.annotation.Component.COMMAND_API;
import static uk.gov.justice.services.messaging.Envelope.metadataFrom;
import static uk.gov.justice.services.messaging.JsonEnvelope.envelopeFrom;

import uk.gov.justice.services.core.annotation.ServiceComponent;
import uk.gov.justice.services.core.requester.Requester;
import uk.gov.justice.services.messaging.JsonEnvelope;
import uk.gov.justice.services.messaging.Metadata;
import uk.gov.moj.cpp.defence.progression.Prosecutor;
import uk.gov.moj.cpp.defence.query.view.ProsecutionCaseAuthority;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import javax.inject.Inject;
import javax.json.JsonArray;
import javax.json.JsonObject;
import javax.json.JsonValue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ProgressionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProgressionService.class);
    private static final String PROGRESSION_QUERY_PROSECUTIONCASE_CAAG = "progression.query.prosecutioncase.caag";
    private static final String PROGRESSION_QUERY_PROSECUTION_CASE = "progression.query.prosecutioncase";
    private static final String PROGRESSION_QUERY_PROSECUTION_CASES = "progression.query.prosecutorid-prosecutionauthorityid-by-case-id";
    private static final String PROGRESSION_QUERY_CASE_EXIST_BY_CASE_URN = "progression.query.case-exist-by-caseurn";
    private static final String CASE_URN = "caseUrn";
    private static final String IS_GROUP_MASTER = "isGroupMaster";
    private static final String CASE_ID = "caseId";
    public static final String PROSECUTION_CASE = "prosecutionCase";
    public static final String PROSECUTION_CASE_IDENTIFIER = "prosecutionCaseIdentifier";
    public static final String PROSECUTION_AUTHORITY_ID = "prosecutionAuthorityId";
    public static final String CASE_IDS = "caseIds";
    public static final String DELIMITER = ",";
    public static final String PROSECUTORS = "prosecutors";
    public static final String PROSECUTOR = "prosecutor";
    public static final String PROSECUTOR_ID = "prosecutorId";

    private int progressionQueryCaseLimit = 20;

    @Inject
    @ServiceComponent(COMMAND_API)
    private Requester requester;


    @SuppressWarnings("squid:S1166")
    public ProsecutionCaseAuthority getProsecutionCaseAuthority(final Metadata metadata, final UUID caseId) {
        final UUID prosecutionAuthorityId = getProsecutorOrProsecutionCaseAuthorityID(metadata, caseId);
        if(nonNull(prosecutionAuthorityId)){
            return ProsecutionCaseAuthority.prosecutionCaseAuthority()
                    .withProsecutionAuthorityId(prosecutionAuthorityId)
                    .build();
        }
        return null;
    }

    public UUID getProsecutorOrProsecutionCaseAuthorityID(final Metadata metadata, final UUID caseId) {
        return getProsecutorOrProsecutionCaseAuthorityID(getProsecutionCaseDetails(metadata, caseId));
    }

    /**
     * Reads the prosecutor id from a {@code progression.query.prosecutioncase} response that the
     * caller already holds, without asking progression again.
     */
    public UUID getProsecutorOrProsecutionCaseAuthorityID(final JsonObject response) {
        if (nonNull(response)) {
            if (hasProsecutorIdFound(response)) {
                return getProsecutorId(response);

            } else if (hasProsecutorDataFound(response)) {
                return getProsecutionAuthorityId(response);
            }
        }
        return null;
    }

    public JsonObject getProsecutionCaseDetails(final Metadata metadata, final UUID caseId) {
        final JsonEnvelope queryEnvelope = envelopeFrom(metadataFrom(metadata)
                        .withName(PROGRESSION_QUERY_PROSECUTION_CASE),
                createObjectBuilder().
                        add(CASE_ID, caseId.toString()).build());

        return requester.requestAsAdmin(queryEnvelope, JsonObject.class).payload();
    }

    @SuppressWarnings("squid:S2629")
    public JsonValue getProsecutionCaseDetailsAsJson(final Metadata metadata, final UUID caseId) {
        final JsonEnvelope queryEnvelope = envelopeFrom(metadataFrom(metadata)
                        .withName(PROGRESSION_QUERY_PROSECUTION_CASE),
                createObjectBuilder().
                        add(CASE_ID, caseId.toString()).build());

        final JsonValue response = requester.requestAsAdmin(queryEnvelope, JsonObject.class).payload();
        if (nonNull(response)) {
            LOGGER.info(response.toString());
        }
        return response;
    }

    public Map<UUID, UUID> getProsecutionAuthorityIdMap(final Metadata metadata, final List<UUID> caseIds) {
        final HashMap<UUID, UUID> prosecutionAuthorityIdMap = new HashMap<>();
        final List<Prosecutor> prosecutors = getProsecutionCaseDetailsForCases(metadata, caseIds);
        prosecutors.stream().forEach(p ->
                prosecutionAuthorityIdMap.putIfAbsent(p.getCaseId(), p.getProsecutionAuthorityId())
        );
        return prosecutionAuthorityIdMap;
    }

    public List<Prosecutor> getProsecutionCaseDetailsForCases(final Metadata metadata, final List<UUID> caseIds) {
        return partition(caseIds, progressionQueryCaseLimit).stream()
                .flatMap(caseIdList -> getProsecutorList(metadata, caseIdList).stream())
                .map(JsonObject.class::cast)
                .map(jsonObject -> Prosecutor.prosecutor()
                        .withCaseId(fromString(jsonObject.getJsonObject(PROSECUTOR).getString(CASE_ID)))
                        //Prosecutor.ProsecutionAuthorityId can contain prosecutorId or prosecution authorityid received from progression.
                        .withProsecutionAuthorityId(jsonObject.getJsonObject(PROSECUTOR).containsKey(PROSECUTOR_ID)
                                        ?fromString(jsonObject.getJsonObject(PROSECUTOR).getString(PROSECUTOR_ID))
                                        :fromString(jsonObject.getJsonObject(PROSECUTOR).getString(PROSECUTION_AUTHORITY_ID)))
                        .build())
                .collect(toList());

    }

    private JsonArray getProsecutorList(final Metadata metadata, final List<UUID> caseIds) {
        final JsonEnvelope queryEnvelope = envelopeFrom(metadataFrom(metadata)
                        .withName(PROGRESSION_QUERY_PROSECUTION_CASES),
                createObjectBuilder().add(CASE_IDS, getCaseIdsAsString(caseIds)).build());

        return requester.requestAsAdmin(queryEnvelope, JsonObject.class).payload().getJsonArray(PROSECUTORS);
    }

    private String getCaseIdsAsString(final List<UUID> caseIds) {
        return caseIds.stream().map(Object::toString).collect(Collectors.joining(DELIMITER));
    }

    /**
     * Resolves a URN to the id of a civil bulk group's lead (master) case, using progression as the
     * source of truth. Defence holds no projection of bulk group cases, so prosecutor-side lookups
     * fall back to this when the URN is not in the defence viewstore (CAD-1943).
     *
     * @return the case id, with the prosecution case response already fetched, only when progression
     * knows the URN and the case is the group master;
     * empty for an unknown URN, a group member that is not the master, a non-group case, or any
     * failure calling progression.
     */
    public Optional<ResolvedCase> findGroupMasterCaseByUrn(final Metadata metadata, final String urn) {
        if (isBlank(urn)) {
            return Optional.empty();
        }
        try {
            final Optional<UUID> caseId = findCaseIdByUrn(metadata, urn.toUpperCase());
            if (caseId.isEmpty()) {
                return Optional.empty();
            }
            final JsonObject prosecutionCaseResponse = getProsecutionCaseDetails(metadata, caseId.get());
            return isGroupMaster(prosecutionCaseResponse)
                    ? Optional.of(ResolvedCase.fromProgression(caseId.get(), prosecutionCaseResponse))
                    : Optional.empty();
        } catch (final RuntimeException e) {
            LOGGER.warn("Unable to resolve group master case from progression for urn {}: {}", urn, e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Optional<UUID> findCaseIdByUrn(final Metadata metadata, final String urn) {
        final JsonEnvelope queryEnvelope = envelopeFrom(metadataFrom(metadata)
                        .withName(PROGRESSION_QUERY_CASE_EXIST_BY_CASE_URN),
                createObjectBuilder().add(CASE_URN, urn).build());

        final JsonObject response = requester.requestAsAdmin(queryEnvelope, JsonObject.class).payload();
        if (nonNull(response) && response.containsKey(CASE_ID)) {
            return Optional.of(fromString(response.getString(CASE_ID)));
        }
        return Optional.empty();
    }

    private static boolean isGroupMaster(final JsonObject prosecutionCaseResponse) {
        return nonNull(prosecutionCaseResponse)
                && prosecutionCaseResponse.containsKey(PROSECUTION_CASE)
                && prosecutionCaseResponse.getJsonObject(PROSECUTION_CASE).getBoolean(IS_GROUP_MASTER, false);
    }

    public JsonObject getProsecutionCaseDetailsForCaag(final Metadata metadata, final UUID caseId) {
        final JsonEnvelope queryEnvelope = envelopeFrom(metadataFrom(metadata)
                        .withName(PROGRESSION_QUERY_PROSECUTIONCASE_CAAG),
                createObjectBuilder().
                        add(CASE_ID, caseId.toString()).build());

        return requester.requestAsAdmin(queryEnvelope, JsonObject.class).payload();
    }


    private boolean hasProsecutorDataFound(final JsonObject response) {
        return response.containsKey(PROSECUTION_CASE) && response.getJsonObject(PROSECUTION_CASE).containsKey(PROSECUTION_CASE_IDENTIFIER) && response.getJsonObject(PROSECUTION_CASE).getJsonObject(PROSECUTION_CASE_IDENTIFIER).containsKey(PROSECUTION_AUTHORITY_ID);
    }

    private boolean hasProsecutorIdFound(final JsonObject response) {
        return response.containsKey(PROSECUTION_CASE) && response.getJsonObject(PROSECUTION_CASE).containsKey(PROSECUTOR) && response.getJsonObject(PROSECUTION_CASE).getJsonObject(PROSECUTOR).containsKey(PROSECUTOR_ID);
    }

    private UUID getProsecutorId(final JsonObject response) {
        return fromString(response.getJsonObject(PROSECUTION_CASE).getJsonObject(PROSECUTOR).getString(PROSECUTOR_ID));
    }

    private UUID getProsecutionAuthorityId(final JsonObject response) {
        return fromString(response.getJsonObject(PROSECUTION_CASE).getJsonObject(PROSECUTION_CASE_IDENTIFIER).getJsonString(PROSECUTION_AUTHORITY_ID).getString());
    }
}
