package dev.projectneutron.neutron.client.look;

/** Where the maps lie: the graphics card, and in tests a stand-in for it. Whatever it cannot do it throws. */
interface MapCard {
    /**
     * A new empty texture of three dimensions.
     *
     * @param numbers whether it holds numbers of 32 bits, and not single bytes
     */
    int make(int wide, int high, int deep, boolean numbers);

    /** Copies the cells of a box of pairs from {@code bits}; its corner and size are even along y and z. */
    void cells(int texture, BlockBits bits, int x, int y, int z, int size);

    /** Copies {@code size} pieces of the coarse level along each side. */
    void coarse(int texture, BlockBits bits, int x, int y, int z, int size);

    void drop(int texture);

    /** From now on faults count; those that others have left behind do not. */
    void listen();

    /** Throws if the card has reported a fault since {@link #listen}. */
    void check(String what);
}
