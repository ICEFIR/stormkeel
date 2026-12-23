package dev.projectneutron.neutron.compat;

/** Every chunk is one. */
public interface BlocksMark {
    /**
     * How often a block came where there was air, or the other way round, since the chunk was loaded. It only grows, so no change
     * can hide another.
     */
    long neutron$blocksMark();
}
