package com.zohaib.wifiguard.backend.storage;

import com.zohaib.wifiguard.backend.core.Core;
import com.zohaib.wifiguard.backend.report.ReportGenerator;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Local session persistence. Stores metrics only, never real passwords. */
public class SessionStore {
    private final File dir;
    public SessionStore(File dir) { this.dir = dir; if (!dir.exists()) dir.mkdirs(); }

    public synchronized File saveReport(Core.SessionInfo s, List<Core.WorkerInfo> workers) throws Exception {
        return saveReport(s, workers, new ReportGenerator.Extras());
    }
    public synchronized File saveReport(Core.SessionInfo s, List<Core.WorkerInfo> workers,
                                        ReportGenerator.Extras x) throws Exception {
        File f = new File(dir, "session-" + s.sessionId + ".json");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(ReportGenerator.toJson(s, workers, x).getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }
    public synchronized File saveCsv(Core.SessionInfo s, List<Core.WorkerInfo> workers) throws Exception {
        return saveCsv(s, workers, new ReportGenerator.Extras());
    }
    public synchronized File saveCsv(Core.SessionInfo s, List<Core.WorkerInfo> workers,
                                     ReportGenerator.Extras x) throws Exception {
        File f = new File(dir, "session-" + s.sessionId + ".csv");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(ReportGenerator.toCsv(s, workers, x).getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }
    public synchronized int clearHistory() {
        int n = 0; File[] files = dir.listFiles();
        if (files != null) for (File f : files) if (f.delete()) n++;
        return n;
    }
}
