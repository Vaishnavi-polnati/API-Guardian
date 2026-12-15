package dev.apiguardian.cli;

import dev.apiguardian.core.parser.SpecParser;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

@Command(name = "validate", mixinStandardHelpOptions = true, description = "Check that a spec can be parsed.")
final class ValidateCommand implements Callable<Integer> {
    @Spec
    CommandSpec spec;

    @Parameters(index = "0", paramLabel = "<spec>")
    Path file;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();
        var result = new SpecParser().parse(file);
        result.warnings().forEach(w -> err.println("warning: " + w));
        if (!result.ok()) {
            result.errors().forEach(e -> err.println("error: " + e));
            return 2;
        }
        out.println("OK: " + file + " (" + result.spec().paths().size() + " paths)");
        return 0;
    }
}
