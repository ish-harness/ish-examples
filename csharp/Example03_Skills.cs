using System;
using System.IO;
using Ish.Harness;

namespace Ish.Examples;

public static class Example03_Skills
{
    public static void Run()
    {
        Console.WriteLine("=== [03] ISH C# Progressive Skills Catalog ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        using var catalog = new SkillCatalog(ish);

        string? skillsPath = null;
        foreach (var candidate in new[]
        {
            Path.Combine(AppContext.BaseDirectory, "../../../../python/skills"),
            "../python/skills",
            "python/skills",
            Path.Combine(AppContext.BaseDirectory, "../../../../../examples/python/skills"),
            "examples/python/skills",
        })
        {
            var resolved = Path.GetFullPath(candidate);
            if (Directory.Exists(resolved))
            {
                skillsPath = resolved;
                break;
            }
        }

        if (skillsPath is not null)
        {
            var res = catalog.AddSearchPath(new SkillsAddSearchPathRequest { Path = skillsPath });
            Console.WriteLine($"Loaded skills ({res.Loaded.Count}): {string.Join(", ", res.Loaded)}");
            var prompt = catalog.GetCatalogPrompt(new SkillsPromptRequest { MaxItems = 5 });
            Console.WriteLine($"Catalog prompt preview: \"{prompt[..Math.Min(80, prompt.Length)]}...\"");
        }
    }
}
