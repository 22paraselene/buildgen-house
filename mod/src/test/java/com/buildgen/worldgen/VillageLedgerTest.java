package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.geom.RectInt;
import com.buildgen.worldgen.VillagePredictor.Result;
import com.buildgen.worldgen.VillagePredictor.Status;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.core.HolderSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.common.IOUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VillageLedgerTest {
    private static Result proposal(int x) {
        var s = new TerrainSurvey.Sample(x * 16 + 8, 8, 72, 72, Optional.empty(), TerrainSurvey.Source.INTERPOLATED, true);
        return new Result(Status.SELECTED, Optional.of(new VillageSurveyRegion.Site(s,9,12)),Optional.empty(),1,0,0);
    }

    @Test
    void diskReloadPreservesEdgesProgressAndSkipsPrediction(@TempDir Path dir) {
        var world = OverworldFixture.create(42);
        var storage = new DimensionDataStorage(dir.toFile(), null, OverworldFixture.VANILLA);
        var ledger = VillageLedger.open(storage, dir, 42);
        var set = VillagePredictorTest.set(9,2,HolderSet.direct(world.generator().getBiomeSource().possibleBiomes().stream().toList()));
        var predictor = VillagePredictorTest.real(world, 42, set, new VillagePredictor.Limits(1,1,16,3));
        var request = ledger.request(-1,-1,"v1");
        var candidate = VillagePredictorTest.run(predictor, request);
        var bounds = new RectInt(-240, 32, -240, 32);
        var chosen = ledger.commit(request,"v1",candidate,bounds,3).orElseThrow();
        assertTrue(chosen.claim().isPresent());
        var edge = new ChunkPos(-15,1);
        assertTrue(ledger.intersecting(edge).contains(chosen));
        assertTrue(ledger.intersecting(new ChunkPos(-16,1)).isEmpty());
        ledger.markBuilt(chosen.cell(), edge);
        assertThrows(IllegalArgumentException.class, () -> ledger.markBuilt(chosen.cell(),new ChunkPos(2,2)));
        storage.save();
        IOUtilities.waitUntilIOWorkerComplete();
        assertTrue(Files.exists(dir.resolve(VillageLedger.ID + ".dat")));
        var reloaded = VillageLedger.open(new DimensionDataStorage(dir.toFile(), null, OverworldFixture.VANILLA),dir,42);
        assertEquals(chosen,reloaded.decision(-1,-1).orElseThrow());
        assertTrue(reloaded.isBuilt(chosen.cell(),edge));
        assertFalse(reloaded.isBuilt(chosen.cell(),new ChunkPos(0,0)));
        reloaded.markBuilt(chosen.cell(), edge);
        assertFalse(reloaded.isDirty());
        var replay = VillagePredictorTest.run(predictor,reloaded.request(-1,-1,"v2"));
        assertEquals(Status.RECORDED,replay.status());
        assertTrue(replay.grid().isEmpty());
    }

    @Test
    void unreadableFileCannotBecomeAnEmptyWorld(@TempDir Path dir) throws Exception {
        var file = dir.resolve(VillageLedger.ID + ".dat");
        byte[] broken = {10, 0, 0, 1};
        Files.write(file, broken);
        var storage = new DimensionDataStorage(dir.toFile(),null,OverworldFixture.VANILLA);
        assertThrows(IllegalStateException.class, () -> VillageLedger.open(storage,dir,42));
        assertThrows(IllegalStateException.class, () -> VillageLedger.open(storage,dir,42));
        storage.save();
        IOUtilities.waitUntilIOWorkerComplete();
        assertArrayEquals(broken, Files.readAllBytes(file));
    }

    @Test
    void staleRequestsMustRecheckSpacingAndFootprintBeforeCommit() {
        var ledger = new VillageLedger(42);
        var first = ledger.request(0,0,"a");
        var second = ledger.request(1,0,"a");
        var claim = ledger.commit(first,"a",proposal(0),new RectInt(-1,32,0,16),4);
        assertTrue(claim.isPresent());
        var neighbor = ledger.request(1,0,"new").neighbors().getFirst();
        assertTrue(VillagePredictor.conflicts(new ChunkPos(3,0),new RectInt(48,64,0,16),1,neighbor));
        assertEquals(claim,ledger.commit(first,"a",proposal(1),new RectInt(0,32,0,16),1));
        assertTrue(ledger.commit(second,"a",proposal(3),new RectInt(48,64,0,16),1).isEmpty());
        assertTrue(ledger.commit(second,"a",proposal(4),new RectInt(31,80,0,16),1).isEmpty());
        assertTrue(ledger.commit(second,"a",proposal(4),new RectInt(32,80,0,16),1).isPresent());
        assertThrows(CompletionException.class, () -> CompletableFuture.runAsync(() -> ledger.request(0,0,"a")).join());
    }

    @Test
    void negativeDecisionsAreVersionedAndIncompleteWorkDoesNotClaim() {
        var ledger = new VillageLedger(42);
        var req = ledger.request(4,4,"v1");
        for (var status : new Status[]{Status.BUDGET,Status.UNCERTAIN,Status.DISABLED,Status.UNSUPPORTED}) {
            assertTrue(ledger.commit(req,"v1",Result.skipped(status),null,0).isEmpty());
        }
        assertFalse(ledger.isDirty());
        ledger.commit(req,"v1",Result.skipped(Status.NO_SITE),null,0);
        assertTrue(ledger.request(4,4,"v1").recorded());
        assertFalse(ledger.request(4,4,"v2").recorded());
        var nbt = ledger.save(new CompoundTag(),OverworldFixture.VANILLA);
        assertTrue(VillageLedger.load(nbt,42).request(4,4,"v1").recorded());
        assertThrows(IllegalArgumentException.class, () -> VillageLedger.load(nbt,43));
        nbt.putInt("version",99);
        assertThrows(IllegalArgumentException.class, () -> VillageLedger.load(nbt,42));
    }
}
