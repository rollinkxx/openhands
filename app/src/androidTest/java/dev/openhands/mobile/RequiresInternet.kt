package dev.openhands.mobile

/**
 * Marks tests that need real internet access and a real OpenHands token supplied through
 * the `openhandsToken` instrumentation argument. Run them in a separate invocation.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class RequiresInternet
