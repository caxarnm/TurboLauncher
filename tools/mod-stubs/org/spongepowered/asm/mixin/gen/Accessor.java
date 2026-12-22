package org.spongepowered.asm.mixin.gen; import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) public @interface Accessor { String value() default ""; }
