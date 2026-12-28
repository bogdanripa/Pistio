import SwiftUI
import PhotosUI
import Shared

/// A person's round picture: their photo (Google's, or one they uploaded) or, until it loads or
/// without one, their initial on a colour that's always the same for them.
struct Avatar: View {
    let name: String
    var picture: String?
    var size: CGFloat = 38
    var ring: Color? = nil
    var ringWidth: CGFloat = 3

    var body: some View {
        ZStack {
            // The letters lie over the circle, not in the layout: a List starts its row lines at a row's first text,
            // and would follow each letter's width.
            Circle().fill(FriendBubble.color(for: name))
                .overlay { Text(Self.initials(name)).font(.system(size: size * 0.4, weight: .heavy, design: .rounded)).foregroundStyle(.white) }
            if let url = PistioServer.pictureURL(picture) {
                AsyncImage(url: url) { phase in
                    if let image = phase.image { image.resizable().scaledToFill() } else { Color.clear }
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .overlay { if let ring { Circle().stroke(ring, lineWidth: ringWidth) } }
    }

    static func initials(_ name: String) -> String {
        let parts = name.replacingOccurrences(of: " (demo)", with: "").split(separator: " ")
        let letters = parts.prefix(2).compactMap(\.first).map(String.init).joined()
        return letters.isEmpty ? "?" : letters.uppercased()
    }
}

/// Settings row: my picture (from Google sign-in by default), with "Change photo" and "Use Google photo".
struct MyPhotoRow: View {
    @Environment(AppModel.self) private var model
    @State private var picture: String?
    @State private var custom = false
    @State private var item: PhotosPickerItem?
    @State private var busy = false
    @State private var failed = false

    var body: some View {
        HStack(spacing: 14) {
            Avatar(name: model.settings.displayName, picture: picture, size: 56)
                .overlay { if busy { ProgressView() } }
            VStack(alignment: .leading, spacing: 6) {
                PhotosPicker(selection: $item, matching: .images) { Text(picture == nil ? SettingsWords.shared.addPhoto(sp: model.speech) : SettingsWords.shared.changePhoto(sp: model.speech)) }
                if custom { Button(SettingsWords.shared.googlePhoto(sp: model.speech)) { Analytics.tap("google_photo"); reset() }.font(.callout) }
                if failed { Text(SettingsWords.shared.photoFailed(sp: model.speech)).font(.caption).foregroundStyle(.red) }
            }
            .buttonStyle(.borderless)
        }
        .task { await load() }
        .onChange(of: item) { _, new in if let new { upload(new) } }
    }

    private func load() async {
        guard model.server.hasSession, let me = try? await model.server.me() else { return }
        picture = me.picture; custom = me.custom
    }

    private func upload(_ item: PhotosPickerItem) {
        busy = true; failed = false
        Task {
            defer { busy = false; self.item = nil }
            guard let data = try? await item.loadTransferable(type: Data.self), let jpeg = Self.squareJPEG(data) else { failed = true; return }
            if let p = try? await model.server.uploadPhoto(jpeg) { picture = p; custom = true } else { failed = true }
        }
    }

    private func reset() {
        busy = true
        Task {
            defer { busy = false }
            if let p = try? await model.server.deletePhoto() { picture = p } else { picture = nil }
            custom = false
        }
    }

    /// Centre-cropped square, 512 px, JPEG: small enough to upload from the slopes.
    static func squareJPEG(_ data: Data) -> Data? {
        guard let image = UIImage(data: data) else { return nil }
        let side = min(image.size.width, image.size.height)
        let target = CGSize(width: 512, height: 512)
        let scale = 512 / side
        // One pixel per point: by default it's the screen's three, and a 1536 px photo is more than the server takes.
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let renderer = UIGraphicsImageRenderer(size: target, format: format)
        let out = renderer.image { _ in
            let w = image.size.width * scale, h = image.size.height * scale
            image.draw(in: CGRect(x: (512 - w) / 2, y: (512 - h) / 2, width: w, height: h))
        }
        return out.jpegData(compressionQuality: 0.8)
    }
}
