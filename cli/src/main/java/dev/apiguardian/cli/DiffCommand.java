package dev.apiguardian.cli;

import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.ApiGuardian;
import dev.apiguardian.core.FailOn;
import dev.apiguardian.core.GuardianConfig;
import dev.apiguardian.core.impact.ConsumerFile;
import dev.apiguardian.core.impact.ConsumerUsage;
import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.core.parser.SpecParser.ParseResult;
import dev.apiguardian.core.report.ConsoleRenderer;
import dev.apiguardian.core.report.JsonRenderer;
import dev.apiguardian.core.report.MarkdownRenderer;
import dev.apiguardian.core.report.RenderOptions;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

@Command(name = "diff", mixinStandardHelpOptions = true, description = "Compare two OpenAPI specs.")
final class DiffCommand implements Callable<Integer> {
    enum Format { console, json, markdown }

    @Spec
    CommandSpec spec;

    @Parameters(index = "0", paramLabel = "<base>", description = "Old spec (usually from main).")
    Path base;

    @Parameters(index = "1", paramLabel = "<head>", description = "New spec (from the PR branch).")
    Path head;

    @Option(names = "--format", defaultValue = "console", description = "console (default), json, markdown.")
    Format format;

    @Option(names = "--output", description = "Write the report to this file instead of stdout.")
    Path output;

    @Option(names = "--fail-on", description = "breaking (default), risky, none.")
    FailOn failOn;

    @Option(names = "--config", description = "Path to apiguardian.yml.")
    Path config;

    @Option(names = "--consumers", description = "consumers.yml for impact analysis.")
    Path consumers;

    @Option(names = "--include-safe", description = "Show safe changes in console output.")
    boolean includeSafe;

    @Option(names = "--include-docs", description = "Show documentation-only changes.")
    boolean includeDocs;

    @Option(names = "--no-color", description = "Disable ANSI colors.")
    boolean noColor;

    @Override
    public Integer call() throws Exception {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();

        ParseResult b = new SpecParser().parse(base);
        ParseResult h = new SpecParser().parse(head);
        if (!b.ok() || !h.ok()) {
            report(err, "base", base, b);
            report(err, "head", head, h);
            return 2; // fail safe: an unreadable spec never passes silently
        }
        GuardianConfig cfg = config == null ? GuardianConfig.defaults() : GuardianConfig.load(config);
        List<ConsumerUsage> usages = consumers == null ? List.of() : ConsumerFile.load(consumers);
        List<String> warnings = new ArrayList<>();
        b.warnings().forEach(w -> warnings.add("base: " + w));
        h.warnings().forEach(w -> warnings.add("head: " + w));

        AnalysisResult result = ApiGuardian.analyze(b.spec(), h.spec(), cfg, usages, failOn, warnings);
        boolean color = !noColor && System.getenv("NO_COLOR") == null && System.console() != null && output == null;
        var opts = new RenderOptions(color, includeSafe, includeDocs, base.toString(), head.toString());
        String text = switch (format) {
            case json -> new JsonRenderer().render(result, opts);
            case markdown -> new MarkdownRenderer().render(result, opts);
            case console -> new ConsoleRenderer().render(result, opts);
        };
        if (output == null) {
            out.print(text);
        } else {
            Files.writeString(output, text);
            err.println("Report written to " + output);
        }
        return result.passed() ? 0 : 1;
    }

    private static void report(PrintWriter err, String label, Path file, ParseResult r) {
        if (!r.ok()) {
            r.errors().forEach(e -> err.println("error: " + label + " spec " + file + ": " + e));
        }
    }
}
