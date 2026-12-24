package me.ddggdd135.slimeae.api.interfaces;

import javax.annotation.Nonnull;
import de.tr7zw.changeme.nbtapi.iface.ReadWriteNBT;
import de.tr7zw.changeme.nbtapi.iface.ReadableNBT;

public interface IBlockDataAdapter<TData extends IBlockData> {
    @Nonnull
    ReadWriteNBT serialize(@Nonnull IBlockData blockData);

    @Nonnull
    TData deserialize(@Nonnull ReadableNBT nbtCompound);
}
