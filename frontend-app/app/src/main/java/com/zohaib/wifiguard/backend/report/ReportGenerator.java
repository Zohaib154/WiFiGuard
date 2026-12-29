package com.zohaib.wifiguard.backend.report;

import com.zohaib.wifiguard.backend.core.Core;
import java.util.List;

public class ReportGenerator {
    public static String toCsv(Core.SessionInfo s, List<Core.WorkerInfo> workers) {
        StringBuilder csv = new StringBuilder();
        csv.append("Session ID,");
        csv.append(s.sessionId);
        csv.append("\n");
        csv.append("Mode,");
        csv.append(s.mode == Core.TargetMode.SIMULATOR ? "Simulator" : "ESP Lab");
        csv.append("\n");
        csv.append("Started At,");
        csv.append(s.startedAtMs / 1000);
        csv.append("\n");
        csv.append("Ended At,");
        csv.append(s.endedAtMs / 1000);
        csv.append("\n");
        csv.append("Total Candidates,");
        csv.append(s.totalCandidates);
        csv.append("\n");
        csv.append("Completed Candidates,");
        csv.append(s.completedCandidates);
        csv.append("\n");
        csv.append("Found,");
        csv.append(s.found ? "Yes" : "No");
        csv.append("\n");
        for (Core.WorkerInfo worker : workers) {
            csv.append(worker.workerId);
            csv.append(",");
            csv.append(worker.displayName);
            csv.append(",");
            csv.append(worker.deviceModel);
            csv.append(",");
            csv.append(worker.state);
            csv.append(",");
            csv.append(worker.benchmarkOpsPerSec);
            csv.append(",");
            csv.append(worker.lastRatePerSec);
            csv.append(",");
            csv.append(worker.efficiencyScore);
            csv.append(",");
            csv.append(worker.batteryPercent);
            csv.append(",");
            csv.append(worker.charging ? "Yes" : "No");
            csv.append(",");
            csv.append(worker.thermalStatus);
            csv.append(",");
            csv.append(worker.bleLatencyMs);
            csv.append(",");
            csv.append(worker.lastSeenAtMs);
            csv.append(",");
            csv.append(worker.completedCandidates);
            csv.append("\n");
        }
        return csv.toString();
    }

    public static String toJson(Core.SessionInfo s, List<Core.WorkerInfo> workers) {
        StringBuilder json = new StringBuilder();
        json.append("{\"sessionId\":\"");
        json.append(s.sessionId);
        json.append("\",\"mode\":\"");
        json.append(s.mode == Core.TargetMode.SIMULATOR ? "Simulator" : "ESP Lab");
        json.append("\",\"startedAt\":");
        json.append(s.startedAtMs / 1000);
        json.append(",\"endedAt\":");
        json.append(s.endedAtMs / 1000);
        json.append(",\"totalCandidates\":");
        json.append(s.totalCandidates);
        json.append(",\"completedCandidates\":");
        json.append(s.completedCandidates);
        json.append(",\"found\":");
        json.append(s.found ? "true" : "false");
        json.append(",\"workers\":[");
        for (int i = 0; i < workers.size(); i++) {
            json.append("{\"workerId\":\"");
            json.append(workers.get(i).workerId);
            json.append("\",\"displayName\":\"");
            json.append(workers.get(i).displayName);
            json.append("\",\"deviceModel\":\"");
            json.append(workers.get(i).deviceModel);
            json.append("\",\"state\":\"");
            json.append(workers.get(i).state);
            json.append("\",\"benchmarkOpsPerSec\":");
            json.append(workers.get(i).benchmarkOpsPerSec);
            json.append(",\"lastRatePerSec\":");
            json.append(workers.get(i).lastRatePerSec);
            json.append(",\"efficiencyScore\":");
            json.append(workers.get(i).efficiencyScore);
            json.append(",\"batteryPercent\":");
            json.append(workers.get(i).batteryPercent);
            json.append(",\"charging\":");
            json.append(workers.get(i).charging ? "true" : "false");
            json.append(",\"thermalStatus\":\"");
            json.append(workers.get(i).thermalStatus);
            json.append("\",\"bleLatencyMs\":");
            json.append(workers.get(i).bleLatencyMs);
            json.append(",\"lastSeenAtMs\":");
            json.append(workers.get(i).lastSeenAtMs);
            json.append(",\"completedCandidates\":");
            json.append(workers.get(i).completedCandidates);
            json.append("\"");
            if (i < workers.size() - 1) {
                json.append(",");
            }
        }
        json.append("]}");
        return json.toString();
    }

    public static int securityScore(boolean wpa3, boolean wpsOff, int passwordLength, boolean lockoutOn) {
        int score = 0;
        if (wpa3) {
            score += 10;
        }
        if (wpsOff) {
            score += 20;
        }
        if (passwordLength > 12) {
            score += 30;
        }
        if (lockoutOn) {
            score += 40;
        }
        return score;
    }

    public static List<String> fixSuggestions(boolean wpa3, boolean wpsOff, int passwordLength, boolean lockoutOn) {
        List<String> suggestions = new ArrayList<>();
        if (!wpa3) {
            suggestions.add("Enable WPA3");
        }
        if (wpsOff) {
            suggestions.add("Enable WPS");
        }
        if (passwordLength <= 12) {
            suggestions.add("Increase password length to at least 13 characters");
        }
        if (!lockoutOn) {
            suggestions.add("Enable lockout policy");
        }
        return suggestions;
    }
}
