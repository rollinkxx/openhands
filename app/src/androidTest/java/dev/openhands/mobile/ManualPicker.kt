package dev.openhands.mobile

/**
 * Marks tests that drive the real system picker. DocumentsUI differs per device and locale, so
 * these are manual probes: the Gradle connected runs exclude them through `notAnnotation`.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class ManualPicker
