package dev.aegis.assistant.application.ports;

import dev.aegis.shared.MemberId;

/**
 * Provider-neutral access to a language model. Implementations translate the request into the provider protocol,
 * perform exactly one call without hidden retries and report the provider's usage. They never execute tools, never
 * reach other hosts than the configured provider endpoint and never log prompts or outputs.
 */
public interface ModelGateway {
    /** Stable provider name used in workload profiles, for example {@code anthropic}. */
    String provider();

    /** Whether server-side credentials are present; checked before every run and call. */
    boolean configured();

    /**
     * Non-secret identity of the credential/configuration currently used by this gateway. A changed value makes
     * earlier connection evidence stale. Implementations should hash credential material rather than return it.
     */
    default String credentialRevision() {
        return configured() ? "configured" : "not-configured";
    }

    /**
     * Whether runs requested by {@code member} may use this provider. A personal credential, such as the owner's
     * Claude subscription, serves only its owner; a household API key serves every member. Checked before every run
     * and call, in addition to the household membership check.
     */
    default boolean allows(MemberId member) {
        return true;
    }

    /**
     * Whether the provider's models accept {@link ContentPart.Image} parts. A gateway without vision keeps the
     * text-only behavior: the executor removes images before calling it.
     */
    default boolean supportsImages() {
        return false;
    }

    /**
     * Performs one model call.
     *
     * @throws ModelCallException with a failure category for every provider or transport failure
     */
    ModelTurn complete(ModelRequest request);
}
