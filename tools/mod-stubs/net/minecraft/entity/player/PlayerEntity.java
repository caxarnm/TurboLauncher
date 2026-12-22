package net.minecraft.entity.player;
public abstract class PlayerEntity extends net.minecraft.entity.LivingEntity { public net.minecraft.screen.PlayerScreenHandler playerScreenHandler; public net.minecraft.screen.ScreenHandler currentScreenHandler; public PlayerInventory inv=new PlayerInventory(); public PlayerInventory getInventory(){return inv;} }
