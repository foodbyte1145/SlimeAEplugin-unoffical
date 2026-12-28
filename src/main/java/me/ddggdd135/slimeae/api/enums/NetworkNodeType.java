package me.ddggdd135.slimeae.api.enums;

import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.abstracts.MEBus;
import me.ddggdd135.slimeae.api.interfaces.IMEController;
import me.ddggdd135.slimeae.api.interfaces.IMECraftDevice;
import me.ddggdd135.slimeae.api.interfaces.IMECraftHolder;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.api.interfaces.IMEStorageObject;
import me.ddggdd135.slimeae.core.slimefun.MEDrive;
import me.ddggdd135.slimeae.core.slimefun.ParallelDriver;
import me.ddggdd135.slimeae.core.slimefun.assembler.LargeMolecularAssembler;
import me.ddggdd135.slimeae.core.slimefun.assembler.MolecularAssembler;

/**
 * 网络节点角色。参考 NetworksExpansion 的 {@code NodeType}：角色是拓扑索引的扩展点，
 * 新增机器时不必改动扫描算法，只需在此声明角色并按需加入 {@link #isTickable()}。
 */
public enum NetworkNodeType {
    CONTROLLER,
    DRIVE,
    ASSEMBLER,
    PARALLEL_DRIVER,
    ENERGY_CELL,
    STORAGE,
    CRAFT_HOLDER,
    CRAFT_DEVICE,
    BUS,
    OTHER;

    /** 由实例推断角色，避免改造全部机器类去声明 NodeType（兼容现有代码）。 */
    @Nullable
    public static NetworkNodeType of(@Nullable IMEObject object) {
        if (object == null) return null;
        if (object instanceof IMEController) return CONTROLLER;
        if (object instanceof MEDrive) return DRIVE;
        if (object instanceof MolecularAssembler || object instanceof LargeMolecularAssembler) return ASSEMBLER;
        if (object instanceof ParallelDriver) return PARALLEL_DRIVER;
        if (object instanceof me.ddggdd135.slimeae.core.slimefun.EnergyCell) return ENERGY_CELL;
        if (object instanceof IMECraftHolder) return CRAFT_HOLDER;
        if (object instanceof IMECraftDevice) return CRAFT_DEVICE;
        if (object instanceof IMEStorageObject) return STORAGE;
        if (object instanceof MEBus) return BUS;
        return OTHER;
    }

    /** 是否参与主线程网络 tick（对应原来的 tickableChildren 判定）。 */
    public boolean isTickable() {
        return this == DRIVE || this == ASSEMBLER || this == PARALLEL_DRIVER;
    }
}
