package dev.projectneutron.neutron.sim;

/**
 * What the search along the ways of rounds did in one tick. It is the same on every machine, however busy.
 *
 * @param ways     how many ways were searched
 * @param blocks   through how many blocks they led, air included
 * @param asked    how often a level was asked for its bodies
 * @param lookedAt how many bodies were compared with a way
 */
public record FlightWork(int ways, int blocks, int asked, int lookedAt) {}
