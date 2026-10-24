package dev.sus.melodytweaks;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

final class RootCommandResult {
    private RootCommandResult() {}
    static String verifiedOutput(int exitCode, String output, String marker) throws IOException {
        List<String> lines = Arrays.asList(output.split("\\r?\\n"));
        if (exitCode != 0 || !lines.contains(marker)) throw new IOException(
                "Root-операция не подтверждена (код " + exitCode + "). Проверьте разрешение su и наличие Melody");
        StringBuilder result = new StringBuilder();
        for (String line : lines) if (!line.equals(marker)) result.append(line).append('\n');
        return result.toString().trim();
    }
}
