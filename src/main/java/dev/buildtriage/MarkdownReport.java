package dev.buildtriage;

final class MarkdownReport {
    static String render(Analysis result) {
        var report = new StringBuilder("# Java build analysis\n\n");
        report.append("**Rules result** ").append(result.rules().category()).append("\n\n")
                .append(result.rules().message()).append("\n\n");
        report.append("**AI result** ").append(result.ai().status()).append("\n\n");
        if (result.ai().status() == Analysis.AiStatus.ACCEPTED) {
            report.append("**Suggested category** ").append(result.ai().category()).append("\n\n")
                    .append(escape(result.ai().hypothesis())).append("\n\n")
                    .append("**Cited evidence** ").append(String.join(", ", result.ai().evidenceIds())).append("\n\n")
                    .append("Review whether the cited lines support the suggestion before making a fix.\n\n");
        } else {
            report.append(result.ai().hypothesis()).append("\n\n");
        }
        if (!result.rules().evidence().isEmpty()) {
            report.append("## Evidence\n\n");
            for (var row : result.rules().evidence()) {
                String location = row.line() == null ? row.source() : row.source() + ", line " + row.line();
                report.append("- **").append(row.id()).append("** (").append(escape(location)).append(") ")
                        .append(escape(row.text())).append("\n");
            }
        }
        for (String note : result.notes()) {
            report.append("\n").append(escape(note)).append("\n");
        }
        return report.toString();
    }

    private static String escape(String value) {
        return value.replace("\r", " ").replace("\n", " ").replace("&", "&amp;")
                .replace("<", "&lt;").replace(">", "&gt;").replace("|", "&#124;")
                .replace("`", "&#96;").replace("[", "&#91;").replace("]", "&#93;")
                .replace("*", "&#42;").replace("@", "&#64;");
    }
}
