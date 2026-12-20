package app.maya;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

public final class MayaEngineTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("maya engine").toFile();
        File exe = new File(dir, MayaEngine.BINARY);
        File dsp = new File(dir, MayaEngine.DSP);
        try {
            check(!MayaEngine.available(MayaEngine.ID, dir));
            check(exe.createNewFile());
            check(MayaEngine.available(MayaEngine.ID, dir));
            check(!MayaEngine.available("qwen3.5-2b", dir));
            check(Arrays.equals(MayaEngine.targets("auto", false), new String[]{"gpu", "cpu"}));
            check(MayaEngine.targets("npu", false).length == 0);
            for (String target : MayaEngine.targets("auto", false)) {
                boolean gpu = "gpu".equals(target);
                File first = new File(dir, "first.gguf"), second = new File(dir, "second.gguf");
                ProcessBuilder pb = MayaEngine.launch(dir, first, second, 8772, target, gpu, "private-key");
                List<String> cmd = pb.command();
                check(!cmd.contains("private-key") && "private-key".equals(pb.environment().get("BUDDY_ENGINE_KEY")));
                check((gpu ? "1" : "0").equals(pb.environment().get("BUDDY_THINK")));
                check(cmd.contains("--gpu-output") == gpu && cmd.contains("--thermal") && cmd.contains("--mtp"));
                check(cmd.subList(cmd.size() - 5, cmd.size()).equals(Arrays.asList(
                    first.getAbsolutePath(), second.getAbsolutePath(), "serve", "8772", MayaEngine.ID)));
                String line = String.join(" ", cmd) + " ";
                check(MayaEngine.orphan(line, 8772) && !MayaEngine.orphan(line, 8773));
                check(!MayaEngine.orphan("other serve 8772 " + MayaEngine.ID + " ", 8772));
            }
            // GPU decode path: tried first for Auto and GPU when the overlay sits next to the model files
            check(Arrays.equals(MayaEngine.targets("auto", false, false), new String[]{"gpu", "cpu"}));
            check(Arrays.equals(MayaEngine.targets("auto", false, true), new String[]{"layers", "gpu", "cpu"}));
            check(Arrays.equals(MayaEngine.targets("gpu", false, true), new String[]{"layers", "gpu"}));
            check(Arrays.equals(MayaEngine.targets("cpu", false, true), new String[]{"cpu"}));
            File overlay = new File(dir, MayaEngine.OVERLAY);
            check(!MayaEngine.hasOverlay(dir) && overlay.createNewFile() && MayaEngine.hasOverlay(dir));
            {
                File first = new File(dir, "first.gguf"), second = new File(dir, "second.gguf");
                ProcessBuilder pb = MayaEngine.launch(dir, first, second, 8772, "layers", false, "private-key");
                List<String> cmd = pb.command();
                check(cmd.contains("--gpu-layers") && cmd.contains(overlay.getAbsolutePath()) && !cmd.contains("--gpu-output")
                      && !cmd.contains("--npu") && !cmd.contains("private-key"));
                check(cmd.subList(cmd.size() - 5, cmd.size()).equals(Arrays.asList(
                    first.getAbsolutePath(), second.getAbsolutePath(), "serve", "8772", MayaEngine.ID)));
                check(MayaEngine.orphan(String.join(" ", cmd) + " ", 8772));
                check(pb.environment().get("MAYA_SYSTEM_CACHE_CUT").endsWith("\n" + MayaEngine.CHAT_FOLDERS));
            }
            Files.delete(overlay.toPath());
            check(!MayaEngine.hasDsp(dir, "SM8650"));
            check(dsp.createNewFile());
            check(MayaEngine.hasDsp(dir, "SM8650-AB") && !MayaEngine.hasDsp(dir, "SM8750"));
            check(Arrays.equals(MayaEngine.targets("auto", true), new String[]{"adaptive", "gpu", "cpu"}));
            check(Arrays.equals(MayaEngine.targets("npu", true), new String[]{"npu"}));
            for (String target : new String[]{"adaptive", "npu"}) {
                ProcessBuilder pb = MayaEngine.launch(dir, new File(dir, "first"), new File(dir, "second"),
                        8772, target, false, "private-key");
                check(pb.command().contains("--npu"));
                check(pb.command().contains("--gpu-output") == "adaptive".equals(target));
                check(dir.getAbsolutePath().equals(pb.environment().get("ADSP_LIBRARY_PATH")));
            }
        } finally {
            Files.deleteIfExists(dsp.toPath());
            Files.deleteIfExists(exe.toPath());
            Files.delete(dir.toPath());
        }
        System.out.println("Maya Engine optional launcher checks passed");
    }
}
