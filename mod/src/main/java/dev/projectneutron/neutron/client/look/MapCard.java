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

    /** Throws if the card has noted a fault. Never throws one away unseen: it might be somebody else's who still has to ask. */
    void check(String what);
}
