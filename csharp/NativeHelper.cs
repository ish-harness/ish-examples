using System;
using System.IO;

namespace Ish.Examples;

public static class NativeHelper
{
    public static string ResolveLibraryPath()
    {
        foreach (var varName in new[] { "ISH_NATIVE_LIBRARY", "ISH_CORE_LIBRARY" })
        {
            var env = Environment.GetEnvironmentVariable(varName);
            if (!string.IsNullOrEmpty(env) && File.Exists(env))
                return env;
        }

        var lib = OperatingSystem.IsWindows() ? "ish_core.dll"
            : OperatingSystem.IsMacOS() ? "libish_core.dylib"
            : "libish_core.so";

        var baseDirs = new[] { Directory.GetCurrentDirectory(), AppContext.BaseDirectory };
        var relPaths = new[]
        {
            Path.Combine("target", "release", lib),
            Path.Combine("..", "ish-harness", "target", "release", lib),
            Path.Combine("..", "..", "ish-harness", "target", "release", lib),
            Path.Combine("..", "..", "..", "..", "ish-harness", "target", "release", lib),
            Path.Combine("..", "..", "..", "..", "..", "ish-harness", "target", "release", lib),
            Path.Combine("..", "..", "..", "..", "target", "release", lib),
            Path.Combine("..", "..", "..", "..", "..", "target", "release", lib),
        };

        foreach (var root in baseDirs)
        {
            foreach (var rel in relPaths)
            {
                var candidate = Path.GetFullPath(Path.Combine(root, rel));
                if (File.Exists(candidate))
                    return candidate;
            }
        }

        throw new FileNotFoundException(
            $"Unable to locate {lib}. Build ish-core in release mode or set ISH_NATIVE_LIBRARY.");
    }
}
