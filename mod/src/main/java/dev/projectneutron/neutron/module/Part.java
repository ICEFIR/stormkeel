package dev.projectneutron.neutron.module;

import net.minecraft.core.BlockPos;

/** A part of a module: where its owner stands, and which of the owner's parts it is. */
public record Part(BlockPos owner, int number) {}
