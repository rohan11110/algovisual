package com.dsaviz.agent;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

/** Instruments only classes compiled from the submission; JDK classes are never rewritten. */
final class TraceTransformer implements ClassFileTransformer {

    private final UserClasses userClasses;

    private final boolean count;

    TraceTransformer(UserClasses userClasses, boolean count) {
        this.userClasses = userClasses;
        this.count = count;
    }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                            ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (className == null || classBeingRedefined != null || loader == null
                || !userClasses.contains(className)) {
            return null;
        }
        try {
            return ClassInstrumenter.instrument(classfileBuffer, userClasses, count);
        } catch (Throwable t) {
            // Leave the class as it is; the run continues with fewer events for it.
            Probe.agentError("could not instrument " + className + ": " + t);
            return null;
        }
    }
}
