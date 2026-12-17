package uk.gov.moj.cpp.defence.service;

import static java.util.Objects.requireNonNull;

import java.util.Optional;
import java.util.UUID;

import javax.json.JsonObject;

/**
 * A case id resolved from a URN, plus the {@code progression.query.prosecutioncase} response when
 * the resolution already fetched it (CAD-1943), so callers in the same request can reuse it
 * instead of asking progression for the same case again.
 */
public final class ResolvedCase {

    private final UUID caseId;
    private final JsonObject prosecutionCaseResponse;

    private ResolvedCase(final UUID caseId, final JsonObject prosecutionCaseResponse) {
        this.caseId = requireNonNull(caseId);
        this.prosecutionCaseResponse = prosecutionCaseResponse;
    }

    /** A case found in the defence viewstore: nothing was fetched from progression. */
    public static ResolvedCase fromDefence(final UUID caseId) {
        return new ResolvedCase(caseId, null);
    }

    /** A case found through progression, with the prosecution case response already fetched. */
    public static ResolvedCase fromProgression(final UUID caseId, final JsonObject prosecutionCaseResponse) {
        return new ResolvedCase(caseId, requireNonNull(prosecutionCaseResponse));
    }

    public UUID getCaseId() {
        return caseId;
    }

    public Optional<JsonObject> getProsecutionCaseResponse() {
        return Optional.ofNullable(prosecutionCaseResponse);
    }
}
