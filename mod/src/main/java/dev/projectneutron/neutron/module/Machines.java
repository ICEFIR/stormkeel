package dev.projectneutron.neutron.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.net.NeutronMachinesPayload;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * All machines, from `data/<namespace>/machines/<name>.json`. The server reads them and tells every player, so both know the same parts,
 * joints and boxes, whatever resource packs a player has. In a world of one's own both sides live in one program and still keep to theirs.
 */
public final class Machines extends SimplePreparableReloadListener<Map<ResourceLocation, String>> {
    private static final int MOST_BYTES = 1 << 20, DEEPEST = 16;
    private static final Logger LOG = LogUtils.getLogger();
    private static final FileToIdConverter FILES = FileToIdConverter.json("machines");
    private static final NeutronMachinesPayload.Arriving ARRIVING = new NeutronMachinesPayload.Arriving();

    private static volatile Map<ResourceLocation, String> files = Map.of();
    private static volatile Map<ResourceLocation, Machine> server = Map.of(), client = Map.of();

    /** Asked anew each time, never kept: after a reload it is another one. */
    public static @Nullable Machine get(Level level, @Nullable ResourceLocation id) {
        return id == null ? null : (level.isClientSide ? client : server).get(id);
    }

    /** What the server has told this client. */
    public static Map<ResourceLocation, Machine> ofClient() {
        return client;
    }

    @Override
    protected Map<ResourceLocation, String> prepare(ResourceManager from, ProfilerFiller profiler) {
        return read(FILES.listMatchingResources(from));
    }

    /** One file that is no good is left out, by name, and the others are read. */
    static Map<ResourceLocation, String> read(Map<ResourceLocation, Resource> from) {
        Map<ResourceLocation, String> read = new TreeMap<>();
        for (var file : from.entrySet()) {
            ResourceLocation id = FILES.fileToId(file.getKey());
            try (var in = file.getValue().open()) {
                byte[] raw = in.readNBytes(MOST_BYTES + 1);
                if (raw.length > MOST_BYTES) {
                    throw new JsonParseException("it is longer than " + MOST_BYTES + " bytes");
                }
                String text = json(new String(raw, StandardCharsets.UTF_8)).toString();
                if (text.length() > NeutronMachinesPayload.MOST_LETTERS) {
                    throw new JsonParseException("it has " + text.length() + " letters, more than " + NeutronMachinesPayload.MOST_LETTERS);
                }
                if (read.size() >= NeutronMachinesPayload.MOST) {
                    throw new JsonParseException("there are more than " + NeutronMachinesPayload.MOST);
                }
                parse(id, text);
                read.put(id, text);
            } catch (IOException | JsonParseException | IllegalStateException e) {
                LOG.error("machine {} cannot be used: {}", id, e.getMessage());
            }
        }
        return read;
    }

    @Override
    protected void apply(Map<ResourceLocation, String> read, ResourceManager from, ProfilerFiller profiler) {
        server = parse(read);
        files = read;
    }

    /** Server only: one more until the next reload, for tests. Players who are here already do not hear of it. */
    public static void learn(ResourceLocation id, String json) {
        Map<ResourceLocation, String> all = new TreeMap<>(files);
        all.put(id, json);
        server = parse(all);
        files = all;
    }

    public static void onDatapackSync(OnDatapackSyncEvent event) {
        var all = NeutronMachinesPayload.all(files);
        event.getRelevantPlayers().forEach(player -> all.forEach(one -> PacketDistributor.sendToPlayer(player, one)));
    }

    /** On a client. Returns whether the machines are others now. */
    public static boolean accept(NeutronMachinesPayload one) {
        Map<ResourceLocation, String> all = ARRIVING.take(one);
        if (all != null) {
            client = parse(all);
        }
        return all != null;
    }

    /** The player leaves the server. */
    public static void forget() {
        client = Map.of();
        ARRIVING.clear();
    }

    private static Map<ResourceLocation, Machine> parse(Map<ResourceLocation, String> texts) {
        Map<ResourceLocation, Machine> out = new HashMap<>();
        texts.forEach((id, text) -> {
            try {
                out.put(id, parse(id, text));
            } catch (JsonParseException | IllegalStateException e) {
                LOG.error("machine {} cannot be used: {}", id, e.getMessage());
            }
        });
        return Map.copyOf(out);
    }

    private static Machine parse(ResourceLocation id, String text) {
        return Machine.read(id.toString(), json(text).getAsJsonObject());
    }

    /** Looks how deep it goes before it is parsed: the parser calls itself for every level, and too many end the whole reload. */
    private static JsonElement json(String text) {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setLenient(true);   // as the parser is
            int depth = 0;
            for (JsonToken next = reader.peek(); next != JsonToken.END_DOCUMENT; next = reader.peek()) {
                switch (next) {
                    case BEGIN_ARRAY -> reader.beginArray();
                    case BEGIN_OBJECT -> reader.beginObject();
                    case END_ARRAY -> reader.endArray();
                    case END_OBJECT -> reader.endObject();
                    case NAME -> reader.nextName();
                    default -> reader.skipValue();
                }
                depth += next == JsonToken.BEGIN_ARRAY || next == JsonToken.BEGIN_OBJECT ? 1 : next == JsonToken.END_ARRAY || next == JsonToken.END_OBJECT ? -1 : 0;
                if (depth > DEEPEST) {
                    throw new JsonParseException("it goes more than " + DEEPEST + " levels deep");
                }
            }
        } catch (IOException | NumberFormatException e) {   // the second for a broken letter code in a text
            throw new JsonParseException(e.getMessage(), e);
        }
        return JsonParser.parseString(text);
    }
}
