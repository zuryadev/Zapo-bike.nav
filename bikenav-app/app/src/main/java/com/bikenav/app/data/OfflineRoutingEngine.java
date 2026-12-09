package com.bikenav.app.data;

import android.util.Log;
import com.graphhopper.GHRequest;
import com.graphhopper.GHResponse;
import com.graphhopper.GraphHopper;
import com.graphhopper.ResponsePath;
import com.graphhopper.util.Instruction;
import com.graphhopper.util.InstructionList;
import com.graphhopper.util.Parameters;
import com.graphhopper.util.PointList;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class OfflineRoutingEngine {
    private volatile GraphHopper hopper = null;
    private volatile String loadedPath = null;
    private volatile String profileName = "car";

    public boolean isReady() { return hopper != null; }

    public synchronized boolean load(File graphDir) {
        if (graphDir == null || !graphDir.exists()) { hopper = null; loadedPath = null; return false; }
        String path = graphDir.getAbsolutePath();
        if (hopper != null && path.equals(loadedPath)) return true;
        close();
        try {
            GraphHopper h = new GraphHopper();
            h.setGraphHopperLocation(path);
            h.importOrLoad();
            if (h.getProfiles() != null && !h.getProfiles().isEmpty()) {
                profileName = h.getProfiles().get(0).getName();
            } else {
                profileName = "car";
            }
            hopper = h;
            loadedPath = path;
            Log.i("BikeNav", "Loaded offline graph: " + path + " profile=" + profileName);
            return true;
        } catch (Throwable e) {
            Log.w("BikeNav", "Offline graph load failed: " + e);
            hopper = null; loadedPath = null; return false;
        }
    }

    public List<RouteResult> getRoutes(double fromLat, double fromLon, double toLat, double toLon) {
        GraphHopper h = hopper;
        ArrayList<RouteResult> out = new ArrayList<RouteResult>();
        if (h == null) return out;
        List<RouteResult> primary = routeOnce(h, fromLat, fromLon, toLat, toLon, false);
        if (primary != null) out.addAll(primary);
        List<RouteResult> alts = routeOnce(h, fromLat, fromLon, toLat, toLon, true);
        if (alts != null) {
            for (RouteResult r : alts) {
                boolean dup = false;
                for (RouteResult ex : out) { if (Math.abs(ex.getDistanceM() - r.getDistanceM()) < 120f) { dup = true; break; } }
                if (!dup) out.add(r);
            }
        }
        if (out.size() > 3) return out.subList(0, 3);
        return out;
    }

    private List<RouteResult> routeOnce(GraphHopper h, double fromLat, double fromLon, double toLat, double toLon, boolean alternatives) {
        try {
            GHRequest req = new GHRequest(fromLat, fromLon, toLat, toLon)
                    .setProfile(profileName)
                    .setLocale(Locale.US);
            req.getHints().putObject(Parameters.Routing.INSTRUCTIONS, true);
            if (alternatives) {
                req.setAlgorithm(Parameters.Algorithms.ALT_ROUTE);
                req.getHints().putObject("alternative_route.max_paths", 3);
                req.getHints().putObject("alternative_route.max_weight_factor", 1.6);
                req.getHints().putObject("alternative_route.max_share_factor", 0.8);
            }
            GHResponse rsp = h.route(req);
            if (rsp.hasErrors()) {
                Log.w("BikeNav", "GH route error: " + rsp.getErrors().get(0).getMessage());
                return null;
            }
            List<ResponsePath> paths = rsp.getAll();
            ArrayList<RouteResult> res = new ArrayList<RouteResult>();
            int max = alternatives ? Math.min(3, paths.size()) : Math.min(1, paths.size());
            for (int i = 0; i < max; i++) {
                RouteResult rr = toRoute(paths.get(i), fromLat, fromLon, toLat, toLon);
                if (rr != null) res.add(rr);
            }
            return res;
        } catch (Throwable e) {
            Log.w("BikeNav", "GH route exception: " + e);
            return null;
        }
    }

    private RouteResult toRoute(ResponsePath path, double fromLat, double fromLon, double toLat, double toLon) {
        if (path.hasErrors()) return null;
        PointList pts = path.getPoints();
        ArrayList<kotlin.Pair<Double, Double>> geom = new ArrayList<kotlin.Pair<Double, Double>>();
        for (int i = 0; i < pts.size(); i++) {
            geom.add(new kotlin.Pair<Double, Double>(pts.getLat(i), pts.getLon(i)));
        }
        ArrayList<RouteStep> steps = new ArrayList<RouteStep>();
        InstructionList instr = path.getInstructions();
        if (instr != null) {
            for (int i = 0; i < instr.size(); i++) {
                Instruction ins = instr.get(i);
                int sign = ins.getSign();
                String name = ins.getName() == null ? "" : ins.getName();
                float dist = (float) ins.getDistance();
                PointList p = ins.getPoints();
                double lat = (p != null && p.size() > 0) ? p.getLat(0) : fromLat;
                double lon = (p != null && p.size() > 0) ? p.getLon(0) : fromLon;
                steps.add(new RouteStep(buildInstruction(sign, name), signToTurn(sign), dist, lat, lon, name));
            }
        }
        if (steps.isEmpty()) {
            steps.add(new RouteStep("Head to destination", "head", (float) path.getDistance(), fromLat, fromLon, ""));
            steps.add(new RouteStep("Arrive at destination", "arrive", 0f, toLat, toLon, ""));
        }
        if (geom.isEmpty()) { geom.add(new kotlin.Pair<Double, Double>(fromLat, fromLon)); geom.add(new kotlin.Pair<Double, Double>(toLat, toLon)); }
        return new RouteResult((float) path.getDistance(), (float) (path.getTime() / 1000f), steps, geom);
    }

    private String signToTurn(int sign) {
        switch (sign) {
            case Instruction.CONTINUE_ON_STREET: return "straight";
            case Instruction.TURN_SLIGHT_RIGHT: return "slight_right";
            case Instruction.TURN_RIGHT: return "right";
            case Instruction.TURN_SHARP_RIGHT: return "sharp_right";
            case Instruction.TURN_SLIGHT_LEFT: return "slight_left";
            case Instruction.TURN_LEFT: return "left";
            case Instruction.TURN_SHARP_LEFT: return "sharp_left";
            case Instruction.FINISH: case Instruction.REACHED_VIA: return "arrive";
            case Instruction.USE_ROUNDABOUT: case Instruction.LEAVE_ROUNDABOUT: return "roundabout";
            case Instruction.U_TURN_LEFT: case Instruction.U_TURN_RIGHT: case Instruction.U_TURN_UNKNOWN: return "uturn";
            case Instruction.KEEP_RIGHT: return "slight_right";
            case Instruction.KEEP_LEFT: return "slight_left";
            default: return "straight";
        }
    }

    private String buildInstruction(int sign, String name) {
        String road = (name != null && !name.trim().isEmpty()) ? name : null;
        String base;
        switch (sign) {
            case Instruction.CONTINUE_ON_STREET: base = "Continue"; break;
            case Instruction.TURN_SLIGHT_RIGHT: base = "Slight right"; break;
            case Instruction.TURN_RIGHT: base = "Turn right"; break;
            case Instruction.TURN_SHARP_RIGHT: base = "Sharp right"; break;
            case Instruction.TURN_SLIGHT_LEFT: base = "Slight left"; break;
            case Instruction.TURN_LEFT: base = "Turn left"; break;
            case Instruction.TURN_SHARP_LEFT: base = "Sharp left"; break;
            case Instruction.FINISH: case Instruction.REACHED_VIA: base = "Arrive at destination"; break;
            case Instruction.USE_ROUNDABOUT: base = "Enter roundabout"; break;
            case Instruction.LEAVE_ROUNDABOUT: base = "Exit roundabout"; break;
            case Instruction.U_TURN_LEFT: case Instruction.U_TURN_RIGHT: case Instruction.U_TURN_UNKNOWN: base = "Make a U-turn"; break;
            case Instruction.KEEP_RIGHT: base = "Keep right"; break;
            case Instruction.KEEP_LEFT: base = "Keep left"; break;
            default: base = "Continue"; break;
        }
        if (road != null && sign != Instruction.FINISH && sign != Instruction.REACHED_VIA) return base + " onto " + road;
        return base;
    }

    public synchronized void close() {
        try { if (hopper != null) hopper.close(); } catch (Throwable ignored) {}
        hopper = null;
        loadedPath = null;
    }
}
