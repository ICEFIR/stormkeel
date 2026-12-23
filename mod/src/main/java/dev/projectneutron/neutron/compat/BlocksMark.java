package dev.projectneutron.neutron.compat;

/** Every chunk is one. */
public interface BlocksMark {
    /**
     * Another number as soon as a block came where there was air, or the other way round, and the old one again when that is
     * undone. It counts from when the chunk was loaded, so it says nothing by itself.
     */
    long neutron$blocksMark();
}
