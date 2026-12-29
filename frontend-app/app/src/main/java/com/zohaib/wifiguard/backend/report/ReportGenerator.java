package com.zohaib.wifiguard.backend.report;

import com.zohaib.wifiguard.backend.core.Core;
import java.util.ArrayList;
import java.util.List;

/** Session report export. All strings are escaped for CSV/JSON. */
public class ReportGenerator {

    /** Extra live-session facts the SessionInfo alone does not carry. */
    public static class Extras {
        public String sessionMode = "";      // "wordlist" | "numeric"
        public long totalWords = 0;
        public long checked = 0;
        public long lockouts = 0;
        public String foundCandidate = "";
        public String espSsid = "";
        public String espBssid = "";
    }

    private static String csv(String s) {
        if (s == null) s = "";
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
    private static String json(String s) {
        if (s == null) s = "";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }

    public static String toCsv(Core.SessionInfo s, List<Core.WorkerInfo> workers) {
        return toCsv(s, workers, new Extras());
    }
    public static String toCsv(Core.SessionInfo s, List<Core.WorkerInfo> workers, Extras x) {
        StringBuilder csv = new StringBuilder();
        csv.append("Session ID,").append(csv(s.sessionId)).append("\n");
        csv.append("Session Mode,").append(csv(
                "wordlist".equals(x.sessionMode) ? "Word list" :
                "numeric".equals(x.sessionMode) ? "Numeric simulator" : "Simulator")).append("\n");
        if ("wordlist".equals(x.sessionMode))
            csv.append("Total Words,").append(x.totalWords).append("\n");
        csv.append("Started At,").append(s.startedAtMs / 1000).append("\n");
        csv.append("Ended At,").append(s.endedAtMs / 1000).append("\n");
        csv.append("Total Candidates,").append(s.totalCandidates).append("\n");
        csv.append("Checked,").append(x.checked).append("\n");
        csv.append("Lockouts,").append(x.lockouts).append("\n");
        csv.append("Found,").append(s.found ? "Yes" : "No").append("\n");
        if (s.found) csv.append("Found Candidate,").append(csv(x.foundCandidate)).append("\n");
        if (!x.espSsid.isEmpty())
            csv.append("ESP Lab,").append(csv(x.espSsid)).append(",").append(csv(x.espBssid)).append("\n");
        csv.append("Worker ID,Name,Model,State,Benchmark,Rate,Battery,Charging,Completed\n");
        for (Core.WorkerInfo w : workers) {
            csv.append(csv(w.workerId)).append(",").append(csv(w.displayName)).append(",")
               .append(csv(w.deviceModel)).append(",").append(csv(String.valueOf(w.state))).append(",")
               .append(w.benchmarkOpsPerSec).append(",").append(w.lastRatePerSec).append(",")
               .append(w.batteryPercent).append(",").append(w.charging ? "Yes" : "No").append(",")
               .append(w.completedCandidates).append("\n");
        }
        return csv.toString();
    }

    public static String toJson(Core.SessionInfo s, List<Core.WorkerInfo> workers) {
        return toJson(s, workers, new Extras());
    }
    public static String toJson(Core.SessionInfo s, List<Core.WorkerInfo> workers, Extras x) {
        StringBuilder j = new StringBuilder();
        j.append("{\"sessionId\":").append(json(s.sessionId));
        j.append(",\"sessionMode\":").append(json(x.sessionMode));
        j.append(",\"totalWords\":").append(x.totalWords);
        j.append(",\"startedAt\":").append(s.startedAtMs / 1000);
        j.append(",\"endedAt\":").append(s.endedAtMs / 1000);
        j.append(",\"totalCandidates\":").append(s.totalCandidates);
        j.append(",\"checked\":").append(x.checked);
        j.append(",\"lockouts\":").append(x.lockouts);
        j.append(",\"found\":").append(s.found);
        j.append(",\"foundCandidate\":").append(json(x.foundCandidate));
        j.append(",\"espLab\":{\"ssid\":").append(json(x.espSsid))
         .append(",\"bssid\":").append(json(x.espBssid)).append("}");
        j.append(",\"workers\":[");
        for (int i = 0; i < workers.size(); i++) {
            Core.WorkerInfo w = workers.get(i);
            if (i > 0) j.append(",");
            j.append("{\"workerId\":").append(json(w.workerId));
            j.append(",\"displayName\":").append(json(w.displayName));
            j.append(",\"deviceModel\":").append(json(w.deviceModel));
            j.append(",\"state\":").append(json(String.valueOf(w.state)));
            j.append(",\"benchmarkOpsPerSec\":").append(w.benchmarkOpsPerSec);
            j.append(",\"lastRatePerSec\":").append(w.lastRatePerSec);
            j.append(",\"batteryPercent\":").append(w.batteryPercent);
            j.append(",\"charging\":").append(w.charging);
            j.append(",\"completedCandidates\":").append(w.completedCandidates);
            j.append("}");
        }
        j.append("]}");
        return j.toString();
    }

    public static int securityScore(boolean wpa3, boolean wpsOff, int passwordLength, boolean lockoutOn) {
        int score = 0;
        if (wpa3) score += 25;
        if (wpsOff) score += 25;
        if (passwordLength > 12) score += 25;
        else if (passwordLength >= 8) score += 10;
        if (lockoutOn) score += 25;
        return score;
    }

    public static List<String> fixSuggestions(boolean wpa3, boolean wpsOff, int passwordLength, boolean lockoutOn) {
        List<String> suggestions = new ArrayList<>();
        if (!wpa3) suggestions.add("Enable WPA3");
        if (!wpsOff) suggestions.add("Turn WPS off");
        if (passwordLength <= 12) suggestions.add("Increase password length to at least 13 characters");
        if (!lockoutOn) suggestions.add("Enable lockout policy");
        return suggestions;
    }
}
