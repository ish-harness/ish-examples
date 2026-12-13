package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.SkillCatalog;
import io.github.ishharness.SkillsAddSearchPathRequest;
import io.github.ishharness.SkillsPromptRequest;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Example03_Skills {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library.toString());
             SkillCatalog catalog = new SkillCatalog(ish)) {
            System.out.println("=== [03] ISH Java Progressive Skills Catalog ===");
            Path skillsPath = null;
            for (String candidate : new String[] {
                "../python/skills",
                "python/skills",
                "ish-examples/python/skills",
                "examples/python/skills",
                "../../examples/python/skills"
            }) {
                Path p = Path.of(candidate).toAbsolutePath().normalize();
                if (Files.exists(p)) {
                    skillsPath = p;
                    break;
                }
            }
            if (skillsPath != null) {
                var res = catalog.addSearchPath(SkillsAddSearchPathRequest.builder().path(skillsPath.toString()).build());
                System.out.println("Loaded skills (" + res.loaded().size() + "): " + String.join(", ", res.loaded()));
                String prompt = catalog.getCatalogPrompt(SkillsPromptRequest.builder().maxItems(5L).build());
                System.out.println("Catalog prompt preview: \"" + prompt.substring(0, Math.min(80, prompt.length())) + "...\"");
            }
        }
    }
}
