import SwiftUI

struct Mapping: Identifiable, Codable {
    var id = UUID()
    var axis = 2, destination = 0, direction = 0
    var rate = false, subtract = false
    var gain = 1.0, dead = 0.05

    func output(_ value: Double) -> Double {
        let v = max(-1,min(1,value))
        let magnitude = max(0,abs(v)-dead)/(1-dead)
        let amount: Double
        switch direction {
        case 1: amount = v > 0 ? magnitude:0
        case 2: amount = v < 0 ? magnitude:0
        default: amount = v < 0 ? -magnitude:magnitude
        }
        return amount*gain*(subtract ? -1:1)
    }
}
struct MappingEditor: View {
    @Binding var maps: [Mapping]
    var body: some View {
        List {
            ForEach($maps) { $map in
                Section {
                    Picker("Axis",selection:$map.axis) {
                        Text("Yaw").tag(0); Text("Pitch").tag(1); Text("Roll").tag(2)
                    }
                    Toggle("Use rotation rate",isOn:$map.rate)
                    Picker("Output",selection:$map.destination) {
                        let names = ["Left X","Left Y","Right X","Right Y","LT","RT","Mouse X","Mouse Y"]
                        ForEach(names.indices,id:\.self) { i in Text(names[i]).tag(i) }
                    }
                    Picker("Direction",selection:$map.direction) {
                        Text("Both").tag(0); Text("Positive").tag(1); Text("Negative").tag(2)
                    }
                    Toggle("Subtract",isOn:$map.subtract)
                    Text("Gain \(Int(map.gain*100))%")
                    Slider(value:$map.gain,in:0.01...4,step:0.01)
                    Text("Dead zone \(Int(map.dead*100))%")
                    Slider(value:$map.dead,in:0...0.4,step:0.01)
                    Button("Remove",role:.destructive) { maps.removeAll { $0.id == map.id } }
                }
            }
            Button("Add mapping") { maps.append(Mapping()) }.disabled(maps.count >= 16)
        }.navigationTitle("Custom motion")
    }
}
