import Foundation
import os
import Shared

/// What the app takes of the phone's memory, for the logs: iOS ends an app that takes too much, and a ski day stops recording
/// (29 Dec 2026: three times in a day on one iPhone, each time just after Pistio left the screen).
enum Memory {
    /// As iOS counts it.
    static var usedMB: Int {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<natural_t>.size)
        let ok = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) { task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count) }
        }
        return ok == KERN_SUCCESS ? Int(info.phys_footprint / 1_048_576) : -1
    }

    /// How much more iOS lets it take right now; less in the background than on screen.
    static var leftMB: Int { Int(os_proc_available_memory() / 1_048_576) }

    static var log: [String: Any] { ["memory_mb": usedMB, "memory_left_mb": leftMB] }
}

/// The app's memory and processor use for the logs (Shared `LoadMeter`; `Load.kt` on Android). Only on the log thread (`Diag.log(later:)`).
enum Load {
    nonisolated(unsafe) private static let meter = LoadMeter(iphone: true)

    static func sample(onScreen: Bool) -> [String: Any] {
        let cpu = Double(clock_gettime_nsec_np(CLOCK_PROCESS_CPUTIME_ID)) / 1e9
        let now = Double(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW)) / 1e9
        return meter.sample(memoryMB: Int32(Memory.usedMB), cpuSeconds: cpu, clock: now, onScreen: onScreen).merging(["memory_left_mb": Memory.leftMB]) { a, _ in a }
    }
}
