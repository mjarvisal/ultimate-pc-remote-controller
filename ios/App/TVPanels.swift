import SwiftUI

struct TVFavorite: Identifiable, Codable, Equatable {
    let kind: String
    let item: TVItem
    var id: String { kind + ":" + item.id }
    static func key(_ device: String) -> String { "tv.favorites.v1." + device }
    static func removeAll(_ device: String) { UserDefaults.standard.removeObject(forKey:key(device)) }
}

struct TVPanels: View {
    @ObservedObject var tv: TVClient
    let device: TVDevice
    @Binding var panel: String
    @State private var draft = ""
    @State private var digits = ""
    @State private var appName = ""
    @State private var appID = ""
    @State private var favorites = [TVFavorite]()

    private func toggle(_ choice: TVFavorite) {
        if favorites.contains(where:{ $0.id == choice.id }) { favorites.removeAll { $0.id == choice.id } }
        else { favorites.append(choice) }
        UserDefaults.standard.set(try? JSONEncoder().encode(favorites),forKey:TVFavorite.key(device.id))
    }
    private func option(_ choice: TVFavorite) -> some View {
        let saved = favorites.contains { $0.id == choice.id }
        return HStack {
            Button {
                switch choice.kind {
                case "App": tv.launch(choice.item.id)
                case "Input": tv.input(choice.item.id)
                default: tv.number(choice.item.id)
                }
            } label: {
                Label(choice.item.name,systemImage:choice.kind == "App" ? "square.grid.2x2" : choice.kind == "Input" ? "tv" : "number")
                    .lineLimit(2).frame(maxWidth:.infinity,minHeight:44,alignment:.leading).contentShape(Rectangle())
            }
            Button { toggle(choice) } label: {
                Image(systemName:saved ? "star.fill":"star").frame(width:44,height:44)
            }.accessibilityLabel((saved ? "Remove from favorites, " : "Save favorite, ") + choice.item.name)
        }
    }

    private var numbers: some View {
        VStack {
            HStack {
                Text(digits.isEmpty ? "Channel" : digits).monospacedDigit()
                Spacer()
                Button("Erase") { if !digits.isEmpty { digits.removeLast() } }.disabled(digits.isEmpty)
            }
            LazyVGrid(columns:Array(repeating:GridItem(.flexible()),count:3)) {
                ForEach([1,2,3,4,5,6,7,8,9,-1,0,-2],id:\.self) { i in
                    Button {
                        if i == -1 {
                            toggle(TVFavorite(kind:"Channel",item:TVItem(id:digits,name:"Channel " + digits)))
                        } else if i == -2 { tv.number(digits); digits = "" }
                        else if digits.count < 8 { digits += String(i) }
                    } label: {
                        Group {
                            if i == -1 {
                                Image(systemName:favorites.contains { $0.id == "Channel:" + digits } ? "star.fill":"star")
                                    .accessibilityLabel("Toggle favorite channel")
                            } else { Text(i == -2 ? "Send":String(i)) }
                        }.frame(maxWidth:.infinity,minHeight:38)
                    }.disabled(i < 0 && digits.isEmpty).buttonStyle(.bordered)
                }
            }
        }
    }

    private var applications: some View {
        VStack(alignment:.leading,spacing:10) {
            ForEach(tv.apps) { item in option(TVFavorite(kind:"App",item:item)) }
            if tv.apps.isEmpty {
                Text("No app list reported. You can save a shortcut using an app ID for this TV.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            DisclosureGroup("Custom app shortcut") {
                TextField("App name",text:$appName)
                TextField("TV app ID",text:$appID).textInputAutocapitalization(.never).autocorrectionDisabled()
                Button("Save to favorites") {
                    let shortcut = TVFavorite(kind:"App",item:TVItem(id:appID,name:String(appName.prefix(64))))
                    if !favorites.contains(where:{ $0.id == shortcut.id }) { toggle(shortcut) }
                    appID = ""
                    appName = ""
                    panel = "Favorites"
                }.disabled(appName.isEmpty || appID.isEmpty || appID.utf8.count > 256)
            }
        }.textFieldStyle(.roundedBorder)
    }

    private var keyboard: some View {
        VStack(alignment:.leading,spacing:10) {
            Text(tv.textReady ? "The TV is ready for text." : "Select a text field on the TV first. Some apps block remote typing.")
                .font(.footnote).foregroundStyle(.secondary)
            TextField("Type on TV",text:$draft,axis:.vertical).lineLimit(1...4)
                .textFieldStyle(.roundedBorder).textInputAutocapitalization(.never).autocorrectionDisabled()
            HStack {
                Button("Delete") { tv.key(.delete) }
                Button("Enter") { tv.key(.enter) }
                Spacer()
                Button("Send") { tv.text(draft); draft = "" }.disabled(draft.isEmpty || draft.utf8.count > 4096)
            }.buttonStyle(.bordered)
        }
    }

    var body: some View {
        VStack(alignment:.leading,spacing:12) {
            Picker("More TV controls",selection:$panel) {
                Image(systemName:"star").tag("Favorites").accessibilityLabel("Favorites")
                Text("Apps").tag("Apps")
                Text("Inputs").tag("Inputs")
                Text("123").tag("Numbers")
                Image(systemName:"keyboard").tag("Keyboard").accessibilityLabel("Keyboard")
            }.pickerStyle(.segmented)
            Text(panel).font(.headline)
            switch panel {
            case "Apps": applications
            case "Inputs":
                if tv.inputs.isEmpty { Button("Open TV input menu") { tv.key(.source) } }
                ForEach(tv.inputs) { item in option(TVFavorite(kind:"Input",item:item)) }
                if device.brand == .samsung {
                    Text("If a direct HDMI key has no effect, use Source and the arrows.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            case "Numbers": numbers
            case "Keyboard": keyboard
            default:
                if favorites.isEmpty {
                    Text("Tap a star in Apps, Inputs or Numbers to save a shortcut for this TV.")
                        .foregroundStyle(.secondary).font(.subheadline)
                }
                ForEach(favorites) { choice in option(choice) }
            }
        }.onAppear {
            let data = UserDefaults.standard.data(forKey:TVFavorite.key(device.id)) ?? Data()
            favorites = (try? JSONDecoder().decode([TVFavorite].self,from:data)) ?? []
        }
    }
}
