package com.buildgen.config;

import java.util.List;

/** Author-selected ground and roof template references and their placement weights. */
public record VerticalLayout(List<String> hosts, String wall, String roof, String flank,
        int wallWeight, int roofWeight, List<Integer> flanks, int wallTop, int flankTop) {
    public VerticalLayout {
        hosts = List.copyOf(hosts);
        flanks = List.copyOf(flanks);
        if (hosts.isEmpty() || hosts.stream().anyMatch(String::isBlank) || wall.isBlank() || roof.isBlank() || flank.isBlank()
                || wallWeight < 0 || roofWeight < 0 || (long) wallWeight + roofWeight < 1
                || flanks.size() != 3 || flanks.stream().anyMatch(w -> w < 0) || flanks.stream().mapToLong(Integer::longValue).sum() == 0
                || wallTop < 5 || wallTop >= 1 << net.minecraft.core.BlockPos.PACKED_Y_LENGTH
                || flankTop < 5 || flankTop >= wallTop) {
            throw new ConfigException("layout.vertical needs hosts, templates, valid mode/count weights and successively lower flank tops");
        }
    }
}
