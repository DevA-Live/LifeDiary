import SwiftUI

private let hourHeight: CGFloat = 52
private let dayWidth: CGFloat = 92

struct TimetableGrid: View {
    let routines: [Routine]
    let canEdit: Bool
    let open: (Routine) -> Void
    private let labels = ["월", "화", "수", "목", "금", "토", "일"]

    var body: some View {
        ScrollViewReader { reader in
            ScrollView([.vertical, .horizontal]) {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: 0) {
                        Color.clear.frame(width: 42, height: 30)
                        ForEach(labels, id: \.self) { Text($0).font(.caption.bold()).frame(width: dayWidth, height: 30) }
                    }.background(.regularMaterial)
                    HStack(alignment: .top, spacing: 0) {
                        VStack(spacing: 0) {
                            ForEach(0..<24) { hour in
                                Text(String(format: "%02d:00", hour)).font(.caption2.monospacedDigit())
                                    .frame(width: 42, height: hourHeight, alignment: .top)
                                    .id(hour)
                            }
                        }
                        ForEach(0..<7) { day in
                            TimelineColumn(day: day, routines: routines, canEdit: canEdit, open: open)
                        }
                    }
                }
            }
            .defaultScrollAnchor(.topLeading)
            .onAppear { reader.scrollTo(8, anchor: .topLeading) }
        }
    }
}

private struct TimelineColumn: View {
    let day: Int
    let routines: [Routine]
    let canEdit: Bool
    let open: (Routine) -> Void
    @State private var selection: ClosedRange<Int>?
    @State private var moving: Int?
    @State private var delta: CGFloat = 0

    private struct Block {
        let routine: Routine
        let slot: Slot
        let start: Int
        let end: Int
    }

    private var positions: (entries: [(Block, Int)], lanes: Int) {
        let blocks = routines.flatMap { routine in
            routine.slots.compactMap { slot -> Block? in
                if slot.day == day {
                    return Block(routine: routine, slot: slot, start: slot.startMinute, end: min(1440, slot.endMinute))
                }
                if slot.day == (day + 6) % 7 && slot.endMinute > 1440 {
                    return Block(routine: routine, slot: slot, start: 0, end: slot.endMinute - 1440)
                }
                return nil
            }
        }.sorted { $0.start < $1.start }
        var endByLane: [Int] = []
        let entries = blocks.map { block in
            if let lane = endByLane.firstIndex(where: { $0 <= block.start }) {
                endByLane[lane] = block.end
                return (block, lane)
            }
            let lane = endByLane.count
            endByLane.append(block.end)
            return (block, lane)
        }
        return (entries, max(1, endByLane.count))
    }

    var body: some View {
        let layout = positions
        let width = dayWidth / CGFloat(layout.lanes)
        ZStack(alignment: .topLeading) {
            VStack(spacing: 0) {
                ForEach(0..<24) { hour in
                    Rectangle().fill(Color.secondary.opacity(hour.isMultiple(of: 2) ? 0.07 : 0.03))
                        .overlay(alignment: .top) { Divider() }
                        .frame(height: hourHeight)
                }
            }
            .contentShape(Rectangle())
            .gesture(SpatialTapGesture().onEnded { gesture in
                let start = minute(gesture.location.y)
                add(start: start, end: min(start + 60, 1440))
            })
            .simultaneousGesture(LongPressGesture(minimumDuration: 0.35).sequenced(before: DragGesture(minimumDistance: 0))
                .onChanged { gesture in
                    guard canEdit, case let .second(true, drag?) = gesture else { return }
                    let start = minute(drag.startLocation.y), end = minute(drag.location.y)
                    selection = min(start, end)...min(1440, max(start, end) + 15)
                }.onEnded { _ in
                    if let selection { add(start: selection.lowerBound, end: selection.upperBound) }
                    selection = nil
                })
            if let selection {
                RoundedRectangle(cornerRadius: 4).fill(Color.accentColor.opacity(0.3))
                    .frame(height: height(selection.upperBound - selection.lowerBound))
                    .offset(y: height(selection.lowerBound)).allowsHitTesting(false)
            }
            ForEach(layout.entries.indices, id: \.self) { index in
                let (block, lane) = layout.entries[index]
                Button { if canEdit { open(block.routine) } } label: {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(block.routine.title).font(.caption.weight(.semibold)).lineLimit(1)
                        Text(minuteLabel(block.start)).font(.caption2.monospacedDigit()).lineLimit(1)
                    }
                    .padding(3).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                    .foregroundStyle(.primary)
                    .background(block.routine.category.tint.opacity(0.29), in: RoundedRectangle(cornerRadius: 4))
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(block.routine.title), \(minuteLabel(block.start))")
                .frame(width: width - 1, height: max(16, height(block.end - block.start)))
                .offset(x: CGFloat(lane) * width, y: height(block.start) + (moving == index ? delta : 0))
                .zIndex(moving == index ? 1 : 0)
                .simultaneousGesture(LongPressGesture(minimumDuration: 0.35).sequenced(before: DragGesture(minimumDistance: 0))
                    .onChanged { gesture in
                        guard canEdit, case let .second(true, drag?) = gesture else { return }
                        moving = index
                        delta = drag.translation.height
                    }.onEnded { _ in
                        if moving == index && abs(delta) > 3 { move(block, by: delta) }
                        moving = nil
                        delta = 0
                    })
            }
        }
        .frame(width: dayWidth, height: 24 * hourHeight)
        .overlay(alignment: .leading) { Divider() }
    }

    private func height(_ minute: Int) -> CGFloat { CGFloat(minute) / 60 * hourHeight }
    private func minute(_ y: CGFloat) -> Int { min(1425, max(0, Int(y / hourHeight * 4) * 15)) }

    private func add(start: Int, end: Int) {
        guard canEdit else { return }
        var routine = Routine()
        routine.times = [Slot(day: day, startMinute: start, endMinute: end)]
        open(routine)
    }

    private func move(_ block: Block, by delta: CGFloat) {
        var routine = block.routine
        let displacement = Int((delta / hourHeight * 4).rounded()) * 15
        let start = min(1439, max(0, block.slot.startMinute + displacement))
        routine.times = routine.slots.map {
            $0 == block.slot ? Slot(day: $0.day, startMinute: start, endMinute: start + $0.endMinute - $0.startMinute) : $0
        }
        open(routine)
    }
}
