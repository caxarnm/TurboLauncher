package net.minecraft.entity;
public abstract class LivingEntity { public EquipmentSlot getPreferredEquipmentSlot(net.minecraft.item.ItemStack s){ return s.kind; } }
