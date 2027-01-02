package com.buildgen.plan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-connected-space light distance field for the current plan intents.
 *
 * <p>The grid is bounded by the plan intents plus a two-cell margin. Every
 * non-air intent blocks light propagation; a light-emitting intent seeds its
 * adjacent open cells, so walls and ceilings split the field into independent
 * rooms/outdoor components. Distances are updated incrementally when a new
 * light is placed. The field is planning-only data and never touches a world
 * light engine.</p>
 */
final class LightField {
    static final int UNSOURCED = 1_000_000;
    private static final int MAX_VOLUME = 2_000_000;
    private static final int[][] DIRECTIONS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0},
        {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private final int minX;
    private final int minY;
    private final int minZ;
    private final int width;
    private final int height;
    private final int depth;
    private final boolean[] blocked;
    private int[] region;
    private final int[] distance;
    private final int[] brightness;

    private LightField(
            int minX, int minY, int minZ, int width, int height, int depth,
            boolean[] blocked, int[] distance, int[] brightness) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.width = width;
        this.height = height;
        this.depth = depth;
        this.blocked = blocked;
        this.distance = distance;
        this.brightness = brightness;
    }

    static LightField of(ComponentContext context, ComponentWorld world) {
        return of(world.values(), context.floorY(), context.lightEmission());
    }

    static LightField of(
            Iterable<BlockIntent> intents, int floorY,
            LightEmissionResolver resolver) {
        List<Located> located = new ArrayList<>();
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        Map<BlockSpec, Integer> emissions = new HashMap<>();
        for (BlockIntent intent : intents) {
            int x = intent.pos().right();
            int y = intent.pos().y() + floorY;
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            int emission = emissions.computeIfAbsent(intent.state(),
                    state -> resolver.emission(state));
            located.add(new Located(x, y, z, intent.state(), emission));
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
            maxZ = Math.max(maxZ, z);
        }
        if (located.isEmpty()) {
            return empty();
        }
        minX -= 2;
        minY -= 2;
        minZ -= 2;
        maxX += 2;
        maxY += 2;
        maxZ += 2;
        int width = maxX - minX + 1;
        int height = maxY - minY + 1;
        int depth = maxZ - minZ + 1;
        long volumeLong = (long) width * height * depth;
        if (volumeLong <= 0 || volumeLong > MAX_VOLUME) {
            return empty();
        }
        int volume = (int) volumeLong;
        boolean[] blocked = new boolean[volume];
        int[] distance = new int[volume];
        int[] brightness = new int[volume];
        java.util.Arrays.fill(distance, UNSOURCED);
        List<Source> sources = new ArrayList<>();
        for (Located cell : located) {
            int x = cell.x() - minX;
            int y = cell.y() - minY;
            int z = cell.z() - minZ;
            int index = ((y * depth) + z) * width + x;
            if (!"minecraft:air".equals(cell.state().id()) && !"minecraft:torch".equals(cell.state().id())) {
                blocked[index] = true;
            }
            if (cell.emission() > 0) {
                sources.add(new Source(cell.x(), cell.y(), cell.z(), cell.emission()));
            }
        }
        LightField field = new LightField(
                minX, minY, minZ, width, height, depth, blocked, distance, brightness);
        IntQueue initial = new IntQueue(Math.max(64, sources.size() * 6));
        IntQueue lit = new IntQueue(Math.max(64, sources.size() * 6));
        for (Source source : sources) {
            field.seedSource(source.x(), source.y(), source.z(), initial);
            field.seedBrightness(source.x(), source.y(), source.z(), source.emission(), lit);
        }
        field.relax(initial);
        field.relaxBrightness(lit);
        return field;
    }

    private static LightField empty() {
        return new LightField(0, 0, 0, 0, 0, 0,
                new boolean[0], new int[0], new int[0]);
    }

    boolean isEmpty() {
        return width == 0 || height == 0 || depth == 0;
    }

    int distanceAt(int x, int y, int z) {
        if (isEmpty()) {
            return -1;
        }
        int index = index(x, y, z);
        if (index < 0 || blocked[index]) {
            return -1;
        }
        return distance[index];
    }

    /**
     * Block-light level left at an open cell by the planned emitters, 0..15.
     * Each solid emitting block lights its open neighbours at emission minus
     * one; levels then decrease by one per six-neighbour step and stop at zero.
     * Blocked cells and cells outside the plan return -1.
     */
    int brightnessAt(int x, int y, int z) {
        if (isEmpty()) {
            return -1;
        }
        int index = index(x, y, z);
        if (index < 0 || blocked[index]) {
            return -1;
        }
        return brightness[index];
    }

    int regionAt(int x, int y, int z) {
        if (isEmpty()) {
            return -1;
        }
        int index = index(x, y, z);
        if (index < 0 || blocked[index]) {
            return -1;
        }
        if (region == null) {
            assignRegions();
        }
        return region[index];
    }

    boolean isOpen(int x, int y, int z) {
        if (isEmpty()) {
            return false;
        }
        int index = index(x, y, z);
        return index >= 0 && !blocked[index];
    }

    /** Adds a newly placed light and updates only the reachable region. */
    void addSource(int x, int y, int z) {
        addSource(x, y, z, 15);
    }

    /** Adds a newly placed emitter with its resolved block-light emission. */
    void addSource(int x, int y, int z, int emission) {
        if (isEmpty()) {
            return;
        }
        IntQueue queue = new IntQueue(64);
        seedSource(x, y, z, queue);
        relax(queue);
        if (emission > 0) {
            IntQueue lit = new IntQueue(64);
            seedBrightness(x, y, z, emission, lit);
            relaxBrightness(lit);
        }
    }

    private int index(int x, int y, int z) {
        if (x < minX || x >= minX + width
                || y < minY || y >= minY + height
                || z < minZ || z >= minZ + depth) {
            return -1;
        }
        return (((y - minY) * depth + (z - minZ)) * width) + (x - minX);
    }

    private void decode(int index, int[] out) {
        int x = index % width;
        int rest = index / width;
        int z = rest % depth;
        int y = rest / depth;
        out[0] = x;
        out[1] = y;
        out[2] = z;
    }

    private void assignRegions() {
        region = new int[blocked.length];
        java.util.Arrays.fill(region, -1);
        int[] queue = new int[blocked.length];
        int[] local = new int[3];
        int nextRegion = 0;
        for (int start = 0; start < blocked.length; start++) {
            if (blocked[start] || region[start] != -1) {
                continue;
            }
            int id = nextRegion++;
            int head = 0;
            int tail = 0;
            region[start] = id;
            queue[tail++] = start;
            while (head < tail) {
                int current = queue[head++];
                decode(current, local);
                for (int[] direction : DIRECTIONS) {
                    int nx = local[0] + direction[0];
                    int ny = local[1] + direction[1];
                    int nz = local[2] + direction[2];
                    int next = index(minX + nx, minY + ny, minZ + nz);
                    if (next >= 0 && !blocked[next] && region[next] == -1) {
                        region[next] = id;
                        queue[tail++] = next;
                    }
                }
            }
        }
    }

    private void seedSource(int x, int y, int z, IntQueue queue) {
        int index = index(x, y, z);
        if (index < 0) {
            return;
        }
        if (!blocked[index]) {
            if (distance[index] > 0) {
                distance[index] = 0;
                queue.add(index);
            }
            return;
        }
        int[] local = new int[3];
        decode(index, local);
        for (int[] direction : DIRECTIONS) {
            int nx = local[0] + direction[0];
            int ny = local[1] + direction[1];
            int nz = local[2] + direction[2];
            int next = index(minX + nx, minY + ny, minZ + nz);
            if (next >= 0 && !blocked[next] && distance[next] > 1) {
                distance[next] = 1;
                queue.add(next);
            }
        }
    }

    private void relax(IntQueue queue) {
        int[] local = new int[3];
        while (!queue.isEmpty()) {
            int current = queue.poll();
            int nextDistance = distance[current] + 1;
            decode(current, local);
            for (int[] direction : DIRECTIONS) {
                int nx = local[0] + direction[0];
                int ny = local[1] + direction[1];
                int nz = local[2] + direction[2];
                int next = index(minX + nx, minY + ny, minZ + nz);
                if (next >= 0 && !blocked[next]
                        && distance[next] > nextDistance) {
                    distance[next] = nextDistance;
                    queue.add(next);
                }
            }
        }
    }

    private void seedBrightness(int x, int y, int z, int emission, IntQueue queue) {
        if (emission <= 0) {
            return;
        }
        int index = index(x, y, z);
        if (index < 0) {
            return;
        }
        if (!blocked[index]) {
            if (brightness[index] < emission) {
                brightness[index] = emission;
                queue.add(index);
            }
            return;
        }
        int level = emission - 1;
        if (level <= 0) {
            return;
        }
        int[] local = new int[3];
        decode(index, local);
        for (int[] direction : DIRECTIONS) {
            int nx = local[0] + direction[0];
            int ny = local[1] + direction[1];
            int nz = local[2] + direction[2];
            int next = index(minX + nx, minY + ny, minZ + nz);
            if (next >= 0 && !blocked[next] && brightness[next] < level) {
                brightness[next] = level;
                queue.add(next);
            }
        }
    }

    private void relaxBrightness(IntQueue queue) {
        int[] local = new int[3];
        while (!queue.isEmpty()) {
            int current = queue.poll();
            int nextLevel = brightness[current] - 1;
            if (nextLevel <= 0) {
                continue;
            }
            decode(current, local);
            for (int[] direction : DIRECTIONS) {
                int nx = local[0] + direction[0];
                int ny = local[1] + direction[1];
                int nz = local[2] + direction[2];
                int next = index(minX + nx, minY + ny, minZ + nz);
                if (next >= 0 && !blocked[next] && brightness[next] < nextLevel) {
                    brightness[next] = nextLevel;
                    queue.add(next);
                }
            }
        }
    }

    /** Zero-boxing growable circular queue of packed grid indices. */
    private static final class IntQueue {
        private int[] data;
        private int head;
        private int tail;
        private int size;

        IntQueue(int initialCapacity) {
            int cap = 16;
            while (cap < initialCapacity) {
                cap <<= 1;
            }
            this.data = new int[cap];
        }

        boolean isEmpty() {
            return size == 0;
        }

        void add(int value) {
            if (size == data.length) {
                int[] grown = new int[data.length << 1];
                int first = data.length - head;
                System.arraycopy(data, head, grown, 0, first);
                System.arraycopy(data, 0, grown, first, head);
                data = grown;
                head = 0;
                tail = size;
            }
            data[tail] = value;
            tail = (tail + 1) & (data.length - 1);
            size++;
        }

        int poll() {
            int value = data[head];
            head = (head + 1) & (data.length - 1);
            size--;
            return value;
        }
    }

    private record Located(int x, int y, int z, BlockSpec state, int emission) {
    }

    private record Source(int x, int y, int z, int emission) {
    }
}
