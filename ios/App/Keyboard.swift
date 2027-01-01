import SwiftUI

struct Board {
    static let all: [[String]] = {
        guard let url = Bundle.main.url(forResource:"Layouts",withExtension:"json"),
              let data = try? Data(contentsOf:url),
              let list = try? JSONDecoder().decode([[String]].self,from:data) else { return [] }
        return list
    }()
    static let positions = [192,49,50,51,52,53,54,55,56,57,48,189,187,81,87,69,82,84,89,85,73,79,80,219,221,65,83,68,70,71,72,74,75,76,186,222,220,226,90,88,67,86,66,78,77,188,190,191,193,32]
    static let rows: [[Int]] = [
        [27,112,113,114,115,116,117,118,119,120,121,122,123,44,145,19],
        [192,49,50,51,52,53,54,55,56,57,48,189,187,8,45,36,33,144,111,106,109],
        [9,81,87,69,82,84,89,85,73,79,80,219,221,220,46,35,34,103,104,105,107],
        [20,65,83,68,70,71,72,74,75,76,186,222,13,100,101,102],
        [160,226,90,88,67,86,66,78,77,188,190,191,161,38,97,98,99,269],
        [162,91,164,32,165,92,93,163,37,40,39,96,110]
    ]
    static let names = [27:"Esc",44:"Prt",145:"Scr",19:"Pause",8:"⌫",45:"Ins",36:"Home",33:"Pg↑",144:"Num",111:"÷",106:"×",109:"−",9:"Tab",46:"Del",35:"End",34:"Pg↓",107:"+",20:"Caps",13:"↵",160:"⇧",161:"⇧",38:"↑",269:"⏎",162:"Ctrl",163:"Ctrl",91:"Win",92:"Win",164:"Alt",165:"AltGr",32:"Space",93:"☰",37:"←",40:"↓",39:"→",110:"."]
    static func label(_ key: Int) -> String {
        if let n = names[key] { return n }
        if (112...123).contains(key) { return "F"+String(key-111) }
        if (96...105).contains(key) { return String(key-96) }
        return String(key)
    }
}
struct PCKeys: View {
    @ObservedObject var r: Remote
    @AppStorage("layout") var alternate = "fi"
    @AppStorage("raw") var raw = false
    @AppStorage("buzz") var buzz = true
    @State var alt = false
    @State var held = Set<Int>()
    @State var sticky = Set<Int>()
    @State var caps = false
    var layout: [String] { Board.all.first { $0[0] == (alt ? alternate:"en") } ?? [] }
    func glyph(_ key: Int) -> String? {
        guard layout.count >= 10, let i = Board.positions.firstIndex(of:key) else { return nil }
        let shift = !held.union(sticky).isDisjoint(with:[160,161])
        let gr = held.contains(165) || sticky.contains(165)
        let layer = (gr ? 8 : caps ? 6 : 4)+(shift ? 1:0)
        let a = layout[layer].components(separatedBy:"\\t")
        if i < a.count && !a[i].isEmpty { return a[i] }
        let base = layout[4].components(separatedBy:"\\t")
        return i < base.count ? base[i] : nil
    }
    func down(_ k: Int) {
        guard held.insert(k).inserted else { return }
        if buzz { UISelectionFeedbackGenerator().selectionChanged() }
        if raw { r.key(k,true); return }
        if [160,161,162,163,164,165,91,92].contains(k) {
            if sticky.contains(k) { sticky.remove(k) } else { sticky.insert(k) }
            return
        }
        if k == 20 { caps.toggle(); return }
        if sticky.isDisjoint(with:[162,163,164,91,92]), let s = glyph(k), !s.isEmpty {
            r.send(5,Data(s.utf8))
        } else {
            for b in sticky { r.key(b,true) }
            r.press(k)
            for b in sticky { r.key(b,false) }
        }
        sticky.removeAll()
    }
    func key(_ k: Int) -> some View {
        Text(k == 32 ? "Space" : glyph(k) ?? Board.label(k))
            .font(.system(size:14,weight:.medium,design:.rounded)).minimumScaleFactor(0.55)
            .frame(width:k == 32 ? 196 : k == 13 ? 72 : 37,height:39)
            .background(held.contains(k) || sticky.contains(k) ? Color.teal : Color.white.opacity(0.13),in:RoundedRectangle(cornerRadius:6))
            .gesture(DragGesture(minimumDistance:0).onChanged { _ in down(k) }.onEnded { _ in
                held.remove(k)
                if raw { r.key(k,false) }
            })
    }
    var body: some View {
        VStack {
            HStack {
                Button(layout.indices.contains(2) ? layout[2]:"US") { alt.toggle() }
                Menu("Layout") {
                    ForEach(Board.all.dropFirst().map { $0 },id:\\.self) { item in
                        Button(item[3]) { alternate = item[0]; alt = true }
                    }
                }
                Toggle("Raw",isOn:$raw).fixedSize()
                Toggle("Haptic",isOn:$buzz).fixedSize()
            }.font(.caption)
            ScrollView([.horizontal,.vertical]) {
                VStack(alignment:.leading,spacing:4) {
                    ForEach(Board.rows.indices,id:\\.self) { row in
                        HStack(spacing:4) { ForEach(Board.rows[row],id:\\.self) { k in key(k) } }
                    }
                }
            }
        }.onChange(of:raw) { _,_ in held.removeAll(); sticky.removeAll(); r.reset() }
    }
}

struct Typing: View {
    @ObservedObject var r: Remote
    @State var draft = ""
    @State var mirrored = ""
    @FocusState var focus: Bool
    func sync(_ value: String) {
        let a = Array(mirrored.unicodeScalars), b = Array(value.unicodeScalars)
        let n = zip(a,b).prefix { $0.0 == $0.1 }.count
        for _ in n..<a.count { r.press(8) }
        var rest = Data()
        for u in b.dropFirst(n) {
            if u.value == 9 || u.value == 10 {
                if !rest.isEmpty { r.send(5,rest); rest = Data() }
                r.press(u.value == 9 ? 9:13)
            } else { rest.append(contentsOf:String(u).utf8) }
        }
        if !rest.isEmpty { r.send(5,rest) }
        mirrored = value
    }
    func commit(_ enter: Bool) {
        sync(draft)
        if enter { r.press(13) }
        mirrored = ""
        draft = ""
        focus = true
    }
    var body: some View {
        HStack {
            Button("Tab") { commit(false); r.press(9) }
            TextField("Type on PC",text:$draft).textFieldStyle(.roundedBorder).focused($focus)
                .onSubmit { commit(true) }
                .onChange(of:draft) { _,s in
                    if s.utf8.count > 4096 { draft = String(s.prefix(512)); return }
                    if r.prefs.live && s.unicodeScalars.count <= 64 { sync(s) }
                }
            Button("⌫") { if draft.isEmpty { r.press(8) } else { draft.removeLast() } }
            Button("Send") { commit(false) }
        }.onAppear { focus = true }
    }
}
