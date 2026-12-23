package dev.projectneutron.neutron.sim;

/**
 * What the search for bodies in the way of rounds did in one tick. It is the same on every machine, however busy.
 *
 * @param asked    how often a level was asked for its bodies
 * @param lookedAt how many bodies were compared with a way
 */
public record FlightWork(int asked, int lookedAt) {}
