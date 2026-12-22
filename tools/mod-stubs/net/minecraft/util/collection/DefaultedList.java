package net.minecraft.util.collection;
public class DefaultedList<E> extends java.util.AbstractList<E> { java.util.ArrayList<E> l=new java.util.ArrayList<>(); public E get(int i){return l.get(i);} public int size(){return l.size();} public void add(int i,E e){l.add(i,e);} }
