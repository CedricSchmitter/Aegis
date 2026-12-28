package dev.aegis.operations.application.api;

/**
 * Reminds the members to renew the sign-in of the AI subscription before it ends. It runs in the recurring job health
 * watch but reads the sign-in at most once an hour, because every read starts the CLI on the host.
 */
public interface AiLoginWatch {
    void check();
}
