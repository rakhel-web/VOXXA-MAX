package com.voxxa.max;

import java.io.BufferedReader;
import java.io.InputStreamReader;

public class VoxxaShellService extends IVoxxaShellService.Stub {
    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String exec(String command) {
        StringBuilder out = new StringBuilder();
        try {
            Process p = new ProcessBuilder("sh", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            p.waitFor();
        } catch (Throwable t) {
            out.append("ERR: ").append(t.getMessage());
        }
        return out.toString();
    }
}
