package net.teramods.alicemod.uecs.model;

public record UecsControlDecision(PresenceCapability capability, CapabilityAvailability availability,
                                  boolean policyAllows, String reason) { }
