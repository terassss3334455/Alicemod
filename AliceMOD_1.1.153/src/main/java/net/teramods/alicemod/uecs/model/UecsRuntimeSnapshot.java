package net.teramods.alicemod.uecs.model;

public record UecsRuntimeSnapshot(
        long sampledAtMillis,
        int loadedClassCount,
        long totalLoadedClassCount,
        long unloadedClassCount,
        int liveThreadCount,
        int daemonThreadCount,
        int peakThreadCount,
        long heapUsedBytes,
        long heapCommittedBytes,
        long heapMaxBytes,
        long gcCollectionCount,
        long gcCollectionMillis) { }
