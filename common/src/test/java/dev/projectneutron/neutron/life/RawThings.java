package dev.projectneutron.neutron.life;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Looks through compiled classes for things that somebody has to free and nobody owns: made anywhere but right inside {@link Lifetime#keep}, or
 * lying in a field that outlives a world.
 *
 * <p>What it cannot see: a thing kept in the wrong lifetime or with a wrong way to free it, what Minecraft makes for us behind an ordinary call, what
 * a method of ours gives back that is no static factory of its own class, whether something that is closed in the same method is closed on every way
 * out of it, a list handed over from elsewhere, and an object that still points to an old world. For those the count while running is there.
 */
final class RawThings {
    private static final String OURS = "dev/projectneutron/";
    private static final String LIFE = OURS + "neutron/life/";
    /** Whoever makes one of these has to end it: by name and by what comes after it in the name of the method. */
    private static final Pattern MAKES = Pattern.compile(String.join("|",
        "org/lwjgl/opengl/\\w+\\.(n?gl(Gen(?!erateMipmap)|Create)\\w*|glFenceSync|glMapBuffer\\w*)",
        "com/mojang/blaze3d/platform/GlStateManager\\.(_?gl(Gen(?!erateMipmap)|Create)\\w*|_genTextures?|glCreate\\w*)",
        "com/mojang/blaze3d/platform/TextureUtil\\.generateTextureId",
        "org/lwjgl/system/MemoryUtil\\.(mem\\w*[aA]lloc\\w*|memASCII|memUTF\\w+)",
        "java/nio/ByteBuffer\\.allocateDirect", "org/lwjgl/BufferUtils\\.create\\w+",
        "java/util/concurrent/Executors\\.new\\w+", "java/lang/Thread\\.(startVirtualThread|ofVirtual|ofPlatform)", "java/util/concurrent/CompletableFuture\\.(run|supply)Async",
        "java/lang/foreign/Arena\\.of\\w+", "java/lang/ref/Cleaner\\.create"));
    /** The same for classes, and all that extend them. */
    private static final Set<String> MADE = Set.of(
        "com/mojang/blaze3d/vertex/VertexBuffer", "com/mojang/blaze3d/vertex/ByteBufferBuilder", "com/mojang/blaze3d/platform/NativeImage",
        "com/mojang/blaze3d/pipeline/RenderTarget", "com/mojang/blaze3d/pipeline/TextureTarget", "com/mojang/blaze3d/pipeline/MainTarget",
        "net/minecraft/client/renderer/texture/AbstractTexture", "net/minecraft/client/renderer/texture/DynamicTexture", "net/minecraft/client/renderer/texture/SimpleTexture",
        "net/minecraft/client/renderer/PostChain", "net/minecraft/client/renderer/ShaderInstance",
        "java/lang/Thread", "java/util/Timer", "java/util/concurrent/ThreadPoolExecutor", "java/util/concurrent/ScheduledThreadPoolExecutor", "java/util/concurrent/ForkJoinPool",
        "net/minecraft/client/resources/sounds/AbstractTickableSoundInstance");
    /** Our own calls into Rust that make something there. */
    private static final Pattern NATIVE = Pattern.compile("native(Create|Build|Open)\\w*");
    private static final Pattern STILL = Pattern.compile("java/util/(List|Set|Map|Map\\$Entry|EnumSet|Collections|Arrays)\\.(of|copyOf|ofEntries|entry|unmodifiable\\w+|empty\\w*|singleton\\w*)"
        + "|java/util/stream/Stream\\.toList|com/google/common/collect/Immutable\\w+(\\$Builder)?\\.\\w+");
    private static final Pattern CHANGES = Pattern.compile("(put|add|offer|push|enqueue|compute|merge|remove|poll|pop|clear|replace|retain|set)\\w*");
    /** Static methods of libraries that change what they are given, or give back another way to change it. */
    private static final Pattern FILLS = Pattern.compile(CHANGES.pattern() + "|(synchronized|checked|newSetFromMap|asLifoQueue|fill|setAll)\\w*");
    private static final Pattern NAME = Pattern.compile("L(" + OURS + "[\\w/$]+)");
    /** Whatever extends one of these lives as long as a piece of the world does, and may lie about in thousands. */
    private static final Set<String> LONG_LIVED = Set.of(
        "net/minecraft/world/level/block/entity/BlockEntity", "net/minecraft/world/entity/Entity", "net/minecraft/world/level/Level", "net/minecraft/world/level/saveddata/SavedData");

    private final Map<String, ClassNode> classes = new HashMap<>();
    private final Map<String, Boolean> isGrowing = new HashMap<>();
    private final Map<String, Integer> found = new TreeMap<>();

    private RawThings() {}

    /** @return each fault as "class.member -> what", with how often it is there if that is more than once */
    static Set<String> in(Collection<Path> folders) {
        RawThings look = new RawThings();
        for (Path folder : folders) {
            try (Stream<Path> files = Files.walk(folder)) {
                files.filter(file -> file.toString().endsWith(".class")).forEach(look::read);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return look.faults();
    }

    static Set<String> in(byte[]... classes) {
        RawThings look = new RawThings();
        for (byte[] each : classes) {
            look.add(each);
        }
        return look.faults();
    }

    private void read(Path file) {
        try {
            add(Files.readAllBytes(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void add(byte[] file) {
        ClassNode node = new ClassNode();
        new ClassReader(file).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        // Tests in the game are not played, and the framework is the one place that may.
        if (!node.name.contains("/gametest/") && !node.name.matches(".*(GameTests?|TwoPlayers)(\\$.*)?") && !(node.name.startsWith(LIFE) && !node.name.contains("Test"))) {
            classes.put(node.name, node);
        }
    }

    private Set<String> faults() {
        Set<String> lasting = lasting();
        for (ClassNode node : classes.values()) {
            node.methods.forEach(method -> calls(node, method));
            for (FieldNode field : node.fields) {
                if ((field.access & Opcodes.ACC_STATIC) != 0) {
                    staticField(node, field);
                } else if (lasting.contains(node.name) && assigned(node, field, false)) {
                    fault(node, field.name, "growing " + shorter(Type.getType(field.desc).getInternalName()));
                }
            }
        }
        Set<String> all = new TreeSet<>();
        found.forEach((what, times) -> all.add(times == 1 ? what : what + " x" + times));
        return all;
    }

    private void fault(ClassNode node, String member, String what) {
        found.merge(shorter(node.name) + "." + member.replaceFirst("^lambda\\$(.*)\\$\\d+$", "$1").replace("<clinit>", "static").replace("<init>", "new") + " -> " + what, 1, Integer::sum);
    }

    /** Without the packages: a class that moves to another one is still the same. */
    private static String shorter(String name) {
        return name.substring(name.lastIndexOf('/') + 1);
    }

    // --- Things that are made ---

    private void calls(ClassNode node, MethodNode method) {
        Deque<TypeInsnNode> begun = new ArrayDeque<>(); // `new` is said before the arguments, the constructor is called after them
        for (AbstractInsnNode at : method.instructions) {
            if (at instanceof TypeInsnNode type && type.getOpcode() == Opcodes.NEW) {
                begun.push(type);
            } else if (at instanceof MethodInsnNode call) {
                boolean isNew = call.name.equals("<init>") && !begun.isEmpty() && call.owner.equals(begun.peek().desc);
                AbstractInsnNode made = isNew ? begun.pop() : at;
                boolean isOurs = isFactory(call.owner, node, method); // whoever calls this method has to own what it gives back
                if ((isNew ? isMade(call.owner) || loops(call) : makes(call)) && !isOurs && !isKept(at, made, node, method) && !(closes(call.owner) && endsHere(made, node, method))) {
                    fault(node, method.name, shorter(call.owner) + "." + (isNew ? "new" : call.name));
                }
            } else if (at instanceof InvokeDynamicInsnNode lambda) {
                for (Object argument : lambda.bsmArgs) { // as in GL33C::glGenBuffers, which nobody could follow
                    if (argument instanceof Handle to && (to.getTag() == Opcodes.H_NEWINVOKESPECIAL ? isMade(to.getOwner()) : makes(to.getOwner(), to.getName(), to.getDesc(), to.getTag() == Opcodes.H_INVOKESTATIC))) {
                        fault(node, method.name, shorter(to.getOwner()) + "::" + to.getName().replace("<init>", "new"));
                    }
                }
            }
        }
    }

    private boolean makes(MethodInsnNode call) {
        return makes(call.owner, call.name, call.desc, call.getOpcode() == Opcodes.INVOKESTATIC);
    }

    private boolean makes(String owner, String name, String desc, boolean isStatic) {
        if (MAKES.matcher(owner + "." + name).matches() || isStatic && isFactory(owner, owner, desc)) {
            return true;
        }
        ClassNode ours = classes.get(owner);
        return ours != null && NATIVE.matcher(name).matches() && ours.methods.stream().anyMatch(m -> m.name.equals(name) && (m.access & Opcodes.ACC_NATIVE) != 0);
    }

    /** Whether a static method of this class gives back something of its own class that has to be closed. That is as good as a constructor. */
    private boolean isFactory(String made, String in, String desc) {
        return made.equals(in) && closes(made) && Type.getReturnType(desc).getSort() == Type.OBJECT && Type.getReturnType(desc).getInternalName().equals(made);
    }

    private boolean isFactory(String made, ClassNode in, MethodNode method) {
        return (method.access & Opcodes.ACC_STATIC) != 0 && isFactory(made, in.name, method.desc);
    }

    private boolean isMade(String name) {
        for (String type = name; type != null; type = classes.containsKey(type) ? classes.get(type).superName : null) {
            if (MADE.contains(type)) {
                return true;
            }
        }
        return closes(name) || repeats(name);
    }

    /** Whether it is a class of ours that somebody has to close. */
    private boolean closes(String name) {
        ClassNode ours = classes.get(name);
        return ours != null && (ours.interfaces.stream().anyMatch(each -> each.equals("java/lang/AutoCloseable") || each.equals("java/io/Closeable") || closes(each)) || closes(ours.superName));
    }

    /** Whether it is a sound of ours that says of itself that it loops. */
    private boolean repeats(String name) {
        ClassNode ours = classes.get(name);
        return ours != null && ours.methods.stream().flatMap(method -> Arrays.stream(method.instructions.toArray())).anyMatch(at -> at instanceof FieldInsnNode put
            && put.getOpcode() == Opcodes.PUTFIELD && put.name.equals("looping"));
    }

    /** What is closed in the same method, as in a `try` with it in brackets. Whether that happens on every way out is not looked at. */
    private static boolean endsHere(AbstractInsnNode made, ClassNode node, MethodNode method) {
        return at(method, at -> at instanceof MethodInsnNode end && end.getOpcode() != Opcodes.INVOKESTATIC && end.name.equals("close") && end.desc.equals("()V")).anyMatch(end -> comesFrom(made, end, 0, node, method));
    }

    private static Stream<AbstractInsnNode> at(MethodNode method, Predicate<AbstractInsnNode> which) {
        return Arrays.stream(method.instructions.toArray()).filter(which);
    }

    /** The one way to have Minecraft's plain sound repeat itself: it says whether it loops. */
    private static boolean loops(MethodInsnNode call) {
        return call.owner.equals("net/minecraft/client/resources/sounds/SimpleSoundInstance") && call.desc.contains("ZI");
    }

    /** The very next call has to be the one that keeps it, and in the place of what is kept. Between them there is only the way to free it. */
    private static boolean isKept(AbstractInsnNode call, AbstractInsnNode made, ClassNode node, MethodNode method) {
        for (AbstractInsnNode at = call.getNext(); at != null; at = at.getNext()) {
            if (at instanceof MethodInsnNode next) {
                if (next.name.equals("valueOf") && next.owner.startsWith("java/lang/")) {
                    continue; // a number that is put into a box
                }
                return next.owner.equals(LIFE + "Lifetime") && next.name.equals("keep") && comesFrom(made, at, 1, node, method)
                    || (next.owner.equals(LIFE + "LimitedList") && next.name.equals("add") || next.owner.equals(LIFE + "LimitedMap") && next.name.equals("put")) && comesFrom(made, at, 0, node, method);
            }
            boolean isHarmless = at instanceof InvokeDynamicInsnNode || at.getOpcode() < 0 || at.getOpcode() == Opcodes.CHECKCAST || at.getOpcode() == Opcodes.GETSTATIC
                || at.getOpcode() >= Opcodes.ACONST_NULL && at.getOpcode() <= Opcodes.ALOAD;
            if (!isHarmless) {
                return false;
            }
        }
        return false;
    }

    // --- Where a value comes from ---

    /** Which instructions may have made each value, for each instruction of a method. What is only stored, loaded or cast is still the same. */
    private static Frame<SourceValue>[] values(ClassNode node, MethodNode method) {
        try {
            return new Analyzer<>(new SourceInterpreter(Opcodes.ASM9) {
                @Override
                public SourceValue copyOperation(AbstractInsnNode at, SourceValue value) {
                    return value;
                }

                @Override
                public SourceValue unaryOperation(AbstractInsnNode at, SourceValue value) {
                    return at.getOpcode() == Opcodes.CHECKCAST ? value : super.unaryOperation(at, value);
                }

                @Override
                public SourceValue naryOperation(AbstractInsnNode at, List<? extends SourceValue> values) {
                    boolean isBox = at instanceof MethodInsnNode call && call.name.equals("valueOf") && call.owner.startsWith("java/lang/") && values.size() == 1;
                    return isBox ? new SourceValue(1, values.getFirst().insns) : super.naryOperation(at, values);
                }
            }).analyze(node.name, method);
        } catch (AnalyzerException e) {
            throw new IllegalStateException(node.name + "." + method.name, e);
        }
    }

    /** @param down so many values lie on top of the one that is meant, when `at` is done */
    private static boolean comesFrom(AbstractInsnNode made, AbstractInsnNode at, int down, ClassNode node, MethodNode method) {
        Frame<SourceValue> frame = values(node, method)[method.instructions.indexOf(at)];
        return frame != null && frame.getStackSize() > down && frame.getStack(frame.getStackSize() - 1 - down).insns.contains(made);
    }

    // --- Fields that outlive a world ---

    /** Of one that may change its value everything counts that can hold on to something, and of the others what can grow. */
    private void staticField(ClassNode node, FieldNode field) {
        Type type = Type.getType(field.desc);
        if ((field.access & Opcodes.ACC_SYNTHETIC) != 0 || type.getSort() != Type.OBJECT) {
            return;
        }
        String name = type.getInternalName();
        if (grows(name) ? !isStill(node, field) : (field.access & Opcodes.ACC_FINAL) == 0 && !name.startsWith("java/lang/")) {
            fault(node, field.name, "static " + shorter(name));
        } else if (name.equals("java/lang/ThreadLocal")) {
            fault(node, field.name, "static ThreadLocal");
        }
    }

    /** Whether it is set once, and either cannot change or is a table: filled with the class and only read afterwards. */
    private boolean isStill(ClassNode node, FieldNode field) {
        return (field.access & Opcodes.ACC_FINAL) != 0 && (!assigned(node, field, true) || classes.values().stream().noneMatch(user -> changes(user, node, field)));
    }

    /** Whether a method that uses it also changes something that can grow, or hands it on to somebody who may. */
    private boolean changes(ClassNode user, ClassNode owner, FieldNode field) {
        for (MethodNode method : user.methods) {
            boolean uses = false;
            boolean changes = false;
            for (AbstractInsnNode at : method.instructions) {
                uses |= at instanceof FieldInsnNode get && get.getOpcode() == Opcodes.GETSTATIC && get.name.equals(field.name) && get.owner.equals(owner.name);
                changes |= at instanceof MethodInsnNode call && CHANGES.matcher(call.name).matches() && grows(call.owner);
            }
            if (uses && !(method.name.equals("<clinit>") && user == owner) && (changes || handsOn(user, owner, field, method))) {
                return true;
            }
        }
        return false;
    }

    /** Follows the value itself through one method: whether it is given back, put into a field or given to somebody who may change it. */
    private static boolean handsOn(ClassNode user, ClassNode owner, FieldNode field, MethodNode method) {
        Frame<SourceValue>[] frames = values(user, method);
        for (int i = 0; i < frames.length; i++) {
            AbstractInsnNode at = method.instructions.get(i);
            int taken; // so many of the uppermost values go to somebody who may do anything with them
            if (at.getOpcode() == Opcodes.ARETURN || at.getOpcode() == Opcodes.PUTFIELD || at.getOpcode() == Opcodes.PUTSTATIC || at.getOpcode() == Opcodes.AASTORE) {
                taken = 1;
            } else if (at instanceof InvokeDynamicInsnNode lambda) {
                boolean isReading = Arrays.stream(lambda.bsmArgs).anyMatch(to -> to instanceof Handle its && isLibrary(its.getOwner()) && !CHANGES.matcher(its.getName()).matches());
                taken = isReading ? 0 : Type.getArgumentTypes(lambda.desc).length;
            } else if (at instanceof MethodInsnNode call && (!isLibrary(call.owner) || call.getOpcode() == Opcodes.INVOKESTATIC && FILLS.matcher(call.name).matches() || call.name.equals("drainTo"))) {
                taken = Type.getArgumentTypes(call.desc).length;
            } else {
                continue;
            }
            for (int down = 0; frames[i] != null && down < taken; down++) {
                if (frames[i].getStack(frames[i].getStackSize() - 1 - down).insns.stream().anyMatch(from -> from instanceof FieldInsnNode get && get.getOpcode() == Opcodes.GETSTATIC
                    && get.name.equals(field.name) && get.owner.equals(owner.name))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whoever copies or reads a collection that is given to them, and does not keep it. */
    private static boolean isLibrary(String owner) {
        return owner.startsWith("java/") || owner.startsWith("com/google/common/") || owner.startsWith("it/unimi/dsi/fastutil/");
    }

    /**
     * Whether something that grows is put into the field.
     *
     * @param unlessSure counts all that is not surely unchangeable; else only what is seen to be made right there
     */
    private boolean assigned(ClassNode node, FieldNode field, boolean unlessSure) {
        if (!grows(Type.getType(field.desc).getSort() == Type.OBJECT ? Type.getType(field.desc).getInternalName() : "")) {
            return false;
        }
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode at : method.instructions) {
                if (at instanceof FieldInsnNode put && (put.getOpcode() == Opcodes.PUTFIELD || put.getOpcode() == Opcodes.PUTSTATIC) && put.name.equals(field.name) && put.owner.equals(node.name)) {
                    AbstractInsnNode from = put.getPrevious();
                    while (from != null && (from.getOpcode() < 0 || from.getOpcode() == Opcodes.CHECKCAST)) {
                        from = from.getPrevious();
                    }
                    if (from instanceof MethodInsnNode call) {
                        boolean isNew = call.name.equals("<init>") && grows(call.owner) || (call.owner + "." + call.name).matches("java/util/Collections\\.(newSetFromMap|synchronized\\w+)|com/google/common/collect/\\w+\\.new\\w+"
                            + "|java/util/concurrent/ConcurrentHashMap\\.newKeySet");
                        if (isNew || unlessSure && !STILL.matcher(call.owner + "." + call.name).matches()) {
                            return true;
                        }
                    } else if (unlessSure) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Whether it is a list, set, map or cache of any library. Those are known here, as the tests have them all. */
    private boolean grows(String name) {
        return isGrowing.computeIfAbsent(name, n -> {
            if (n.startsWith(OURS) || n.isEmpty()) {
                return false;
            }
            try {
                Class<?> type = Class.forName(n.replace('/', '.'), false, RawThings.class.getClassLoader());
                return Collection.class.isAssignableFrom(type) || Map.class.isAssignableFrom(type) || n.startsWith("com/google/common/c") || n.startsWith("it/unimi/dsi/fastutil/");
            } catch (ClassNotFoundException | LinkageError e) {
                return false;
            }
        });
    }

    /** Classes of ours of which something lives as long as a world: what static fields and pieces of the world lead to, from field to field. */
    private Set<String> lasting() {
        Set<String> all = new HashSet<>();
        Deque<String> next = new ArrayDeque<>();
        Map<String, List<String>> below = new HashMap<>();
        for (ClassNode node : classes.values()) {
            below.computeIfAbsent(node.superName, k -> new ArrayList<>()).add(node.name);
            node.interfaces.forEach(each -> below.computeIfAbsent(each, k -> new ArrayList<>()).add(node.name));
            if (isLongLived(node.name)) {
                next.add(node.name);
            }
            node.fields.stream().filter(field -> (field.access & Opcodes.ACC_STATIC) != 0).forEach(field -> next.addAll(named(field)));
        }
        while (!next.isEmpty()) {
            String name = next.pop();
            ClassNode node = classes.get(name);
            if (node == null || !all.add(name)) {
                continue;
            }
            next.addAll(below.getOrDefault(name, List.of()));
            next.add(node.superName);
            node.fields.stream().filter(field -> (field.access & Opcodes.ACC_STATIC) == 0).forEach(field -> next.addAll(named(field)));
        }
        return all;
    }

    /** Our own classes are only read, never loaded: the game forbids that for mixins. */
    private boolean isLongLived(String name) {
        String above = name;
        while (classes.containsKey(above)) {
            above = classes.get(above).superName;
        }
        try {
            for (Class<?> type = Class.forName(above.replace('/', '.'), false, RawThings.class.getClassLoader()); type != null; type = type.getSuperclass()) {
                if (LONG_LIVED.contains(type.getName().replace('.', '/'))) {
                    return true;
                }
            }
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
        return false;
    }

    /** Our classes that this field may hold, also as what is in its list. */
    private static List<String> named(FieldNode field) {
        List<String> names = new ArrayList<>();
        Matcher each = NAME.matcher(field.signature == null ? field.desc : field.signature);
        while (each.find()) {
            names.add(each.group(1));
        }
        return names;
    }
}
