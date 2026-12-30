package com.rrajath.grove.testing.support

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * Prints every uncaught coroutine exception in unit tests. kotlinx-coroutines-test reports
 * such a leak in whichever `runTest` comes next, as a suppressed exception that Gradle's
 * console output drops, so CI otherwise names only the innocent test.
 * Registered in META-INF/services.
 */
class LeakedCoroutineExceptionLogger :
    AbstractCoroutineContextElement(CoroutineExceptionHandler),
    CoroutineExceptionHandler {

    override fun handleException(context: CoroutineContext, exception: Throwable) {
        System.err.println("LEAKED COROUTINE EXCEPTION on ${Thread.currentThread().name} in $context")
        exception.printStackTrace()
    }
}
