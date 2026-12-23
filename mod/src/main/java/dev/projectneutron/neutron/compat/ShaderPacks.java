package dev.projectneutron.neutron.compat;

import dev.projectneutron.neutron.Neutron;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Whether a shader pack draws the world: then shaders of mods are not used, says Iris. It is asked through its public interface, and only if it is there. */
public final class ShaderPacks {
    private static final MethodHandle ASK = find("net.irisshaders.iris.api.v0.IrisApi");

    private ShaderPacks() {}

    private static MethodHandle find(String name) {
        try {
            Class<?> api = Class.forName(name);
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            Object iris = lookup.findStatic(api, "getInstance", MethodType.methodType(api)).invoke();
            return lookup.findVirtual(api, "isShaderPackInUse", MethodType.methodType(boolean.class)).bindTo(iris);
        } catch (ClassNotFoundException e) {
            return MethodHandles.constant(boolean.class, false);
        } catch (Throwable e) {
            Neutron.LOGGER.warn("Iris is here but does not answer, so shields are drawn as with a shader pack", e);
            return MethodHandles.constant(boolean.class, true);
        }
    }

    public static boolean inUse() {
        try {
            return (boolean) ASK.invokeExact();
        } catch (Throwable e) {
            return true;
        }
    }
}
