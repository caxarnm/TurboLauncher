package net.minecraft.client.gui;
public interface Element { default boolean mouseClicked(double a,double b,int c){return false;} default boolean mouseReleased(double a,double b,int c){return false;} default boolean mouseDragged(double a,double b,int c,double d,double e){return false;} }
