package net.teramods.alicemod.uecs.analysis;

import java.util.List;

/** Parsed class-file declaration metadata; class initializers and methods are never executed. */
public record UecsClassMetadata(String className, String superName, List<String> interfaces,
                                int majorVersion, int fieldCount, int methodCount,
                                List<String> memberSamples, int methodReferenceCount,
                                int fieldReferenceCount) {
    public UecsClassMetadata {
        interfaces = interfaces == null ? List.of() : List.copyOf(interfaces);
        memberSamples = memberSamples == null ? List.of() : List.copyOf(memberSamples);
    }
}
