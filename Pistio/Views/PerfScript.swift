import SwiftUI
import MapKit
import Shared

/// `-perfScript 1` (with `-perf 1`): once a ski area is on the map, pans and zooms the camera through a
/// fixed tour so map performance can be compared build to build. Does nothing otherwise.
struct PerfScript: ViewModifier {
    @Environment(AppModel.self) private var model
    @Binding var camera: MapCameraPosition

    func body(content: Content) -> some View {
        // `-perfWaitRecording 1`: the tour starts once a recording is on (e.g. a `-demoDay YES` morning).
        content.task(id: "\(model.map?.id ?? "")|\(model.recorder.isRecording)") {
            guard Perf.enabled, UserDefaults.standard.bool(forKey: "perfScript"), let box = model.map?.boundingBox else { return }
            if UserDefaults.standard.bool(forKey: "perfWaitRecording") && !model.recorder.isRecording { return }
            try? await Task.sleep(for: .seconds(6))
            Perf.log.info("perf script: start")
            let c = box.center
            // Zoomed out over the whole area, then in close, panning across the slopes.
            let steps: [(dLat: Double, dLon: Double, metres: Double)] = [
                (0, 0, 9000), (0.01, 0.0, 6000), (-0.01, 0.01, 4000), (0.0, -0.01, 2500), (0.005, 0.005, 1500),
                (-0.005, 0.005, 1500), (-0.005, -0.005, 1200), (0.005, -0.005, 1200), (0.0, 0.0, 3000), (0.01, 0.01, 6000),
                (0, 0, 9000), (0.0, 0.0, 2000),
            ]
            for s in steps {
                if Task.isCancelled { return }
                let at = Coordinate(latitude: c.latitude + s.dLat, longitude: c.longitude + s.dLon)
                withAnimation(.easeInOut(duration: 1)) { camera = .region(BoundingBox.companion.around(c: at, metres: s.metres).region) }
                try? await Task.sleep(for: .milliseconds(1500))
            }
            Perf.log.info("perf script: done")
        }
    }
}

extension View {
    func perfScript(camera: Binding<MapCameraPosition>) -> some View { modifier(PerfScript(camera: camera)) }
}
