package net.minecraft.client.gui.screen;
public abstract class Screen extends net.minecraft.client.gui.AbstractParentElement implements net.minecraft.client.gui.Drawable { public int width,height; protected Screen(net.minecraft.text.Text t){} public void close(){} public void render(net.minecraft.client.gui.DrawContext c,int a,int b,float d){} }
