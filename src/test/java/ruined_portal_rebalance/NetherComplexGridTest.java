package ruined_portal_rebalance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetherComplexGridTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.init();
	}

	@Test
	void modMainClassLoads() {
		assertNotNull(RuinedPortalRebalance.MOD_ID);
		assertEquals("ruined_portal_rebalance", RuinedPortalRebalance.MOD_ID);
	}

	@Test
	void startChunkIsIdempotentOnTheStart() {
		long seed = 42L;
		ChunkPos start = NetherComplexGrid.startChunk(seed, 0, 0);
		assertEquals(start, NetherComplexGrid.startChunk(seed, start.x(), start.z()));
		assertTrue(NetherComplexGrid.isStructureChunk(seed, start.x(), start.z()));
	}

	@Test
	void onlyStartChunkIsStructureChunk() {
		long seed = 12345L;
		ChunkPos start = NetherComplexGrid.startChunk(seed, 10, 10);
		assertTrue(NetherComplexGrid.isStructureChunk(seed, start.x(), start.z()));
		assertFalse(NetherComplexGrid.isStructureChunk(seed, start.x() + 1, start.z()));
	}

	@Test
	void overworldAnchorIsEightTimesNetherLanding() {
		long seed = 42L;
		ChunkPos nether = new ChunkPos(3, -5);
		BlockPos landing = NetherComplexGrid.netherLanding(seed, nether);
		ChunkPos overworld = NetherComplexGrid.overworldAnchorChunk(seed, nether);
		assertEquals(ChunkPos.containing(new BlockPos(
				landing.getX() * NetherComplexGrid.NETHER_CHUNKS_PER_OVERWORLD_REGION,
				0,
				landing.getZ() * NetherComplexGrid.NETHER_CHUNKS_PER_OVERWORLD_REGION
		)), overworld);
	}

	@Test
	void overworldAnchorMatchesStructureStarts() {
		long seed = 999L;
		ChunkPos netherStart = NetherComplexGrid.startChunk(seed, 0, 0);
		ChunkPos ow = NetherComplexGrid.overworldAnchorChunk(seed, netherStart);
		assertTrue(NetherComplexGrid.isOverworldAnchorChunk(seed, ow.x(), ow.z()));
		assertFalse(NetherComplexGrid.isOverworldAnchorChunk(seed, ow.x() + 1, ow.z()));
	}

	@Test
	void everyRegionHasExactlyOneStart() {
		long seed = 42L;
		int spacing = NetherComplexGrid.SPACING;
		for (int regionX = -1; regionX <= 1; regionX++) {
			for (int regionZ = -1; regionZ <= 1; regionZ++) {
				int originX = regionX * spacing;
				int originZ = regionZ * spacing;
				ChunkPos expected = NetherComplexGrid.startChunk(seed, originX, originZ);
				int starts = 0;
				for (int x = 0; x < spacing; x++) {
					for (int z = 0; z < spacing; z++) {
						if (NetherComplexGrid.isStructureChunk(seed, originX + x, originZ + z)) {
							starts++;
						}
					}
				}
				assertEquals(1, starts, "region " + regionX + "," + regionZ);
				assertEquals(expected, NetherComplexGrid.startChunk(seed, expected.x(), expected.z()));
			}
		}
	}

	@Test
	void neighboringStartsKeepTheVanillaMinimumGap() {
		long[] seeds = {1L, 42L, -99L, 123456789L};
		int minimum = NetherComplexGrid.SEPARATION + 1;
		for (long seed : seeds) {
			for (int regionX = -2; regionX <= 2; regionX++) {
				for (int regionZ = -2; regionZ <= 2; regionZ++) {
					ChunkPos start = NetherComplexGrid.startChunk(
							seed,
							regionX * NetherComplexGrid.SPACING,
							regionZ * NetherComplexGrid.SPACING
					);
					for (int offsetX = -1; offsetX <= 1; offsetX++) {
						for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
							if (offsetX == 0 && offsetZ == 0) {
								continue;
							}
							ChunkPos other = NetherComplexGrid.startChunk(
									seed,
									(regionX + offsetX) * NetherComplexGrid.SPACING,
									(regionZ + offsetZ) * NetherComplexGrid.SPACING
							);
							int gap = Math.max(Math.abs(start.x() - other.x()), Math.abs(start.z() - other.z()));
							assertTrue(gap >= minimum, start + " and " + other + " are " + gap + " chunks apart");
						}
					}
				}
			}
		}
	}

	/**
	 * Spacing 22 is the feel tuning: (27/22)^2 is about 1.51 attempts versus vanilla.
	 * This locks the shipped grid to the replica. It does not count structures in a box.
	 */
	@Test
	void shippedComplexesMatchTheTighterGrid() throws IOException {
		assertEquals(22, NetherComplexGrid.SPACING);
		assertEquals(4, NetherComplexGrid.SEPARATION);
		try (InputStream in = NetherComplexGrid.class.getResourceAsStream(
				"/data/minecraft/worldgen/structure_set/nether_complexes.json")) {
			assertNotNull(in, "nether_complexes.json");
			JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			JsonObject placement = root.getAsJsonObject("placement");
			assertEquals("minecraft:random_spread", placement.get("type").getAsString());
			assertEquals(NetherComplexGrid.SPACING, placement.get("spacing").getAsInt());
			assertEquals(NetherComplexGrid.SEPARATION, placement.get("separation").getAsInt());
			assertEquals(NetherComplexGrid.SALT, placement.get("salt").getAsInt());
			assertFalse(placement.has("frequency"), "default frequency is 1, so every cell still attempts a complex");
			if (placement.has("spread_type")) {
				assertEquals("linear", placement.get("spread_type").getAsString());
			}
			int bastion = -1;
			int fortress = -1;
			for (JsonElement element : root.getAsJsonArray("structures")) {
				JsonObject entry = element.getAsJsonObject();
				int weight = entry.get("weight").getAsInt();
				String structure = entry.get("structure").getAsString();
				if ("minecraft:bastion_remnant".equals(structure)) {
					bastion = weight;
				} else if ("minecraft:fortress".equals(structure)) {
					fortress = weight;
				}
			}
			assertEquals(4, bastion);
			assertEquals(1, fortress);
		}
	}

	@Test
	void overworldPlacementTypeRegisters() {
		OverworldNetherComplexAnchorPlacement.register();
		assertSame(
				OverworldNetherComplexAnchorPlacement.CODEC,
				BuiltInRegistries.STRUCTURE_PLACEMENT.getValue(
						Identifier.fromNamespaceAndPath(RuinedPortalRebalance.MOD_ID, "overworld_nether_complex_anchor"))
		);
	}
}
