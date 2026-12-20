import CoreBluetooth
import Foundation
import Network

/// The Bluetooth way in, for when Wi-Fi drops (docs/PROTOCOL.md, "Bluetooth"). Advertises this Mac's id as a
/// BLE service, opens an L2CAP channel, and pipes each phone that connects into the phone listener on
/// localhost, so it gets the same handshake and encryption as Wi-Fi.
final class Bluetooth: NSObject, CBPeripheralManagerDelegate {
    static let shared = Bluetooth()

    private var manager: CBPeripheralManager?
    private var bridges: [Bridge] = []
    private var psm: CBL2CAPPSM?

    func start() {
        manager = CBPeripheralManager(delegate: self, queue: nil)
    }

    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        // Bluetooth turning off drops the channel and service; publish them again when it's back. A sleep and wake
        // reports poweredOn again with the old channel still held, and publishing on top of it fails, so free it first.
        guard peripheral.state == .poweredOn else { return }
        if let psm { peripheral.unpublishL2CAPChannel(psm); self.psm = nil }
        peripheral.publishL2CAPChannel(withEncryption: false)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didPublishL2CAPChannel psm: CBL2CAPPSM, error: Error?) {
        guard error == nil else {
            // Usually a channel another Myna left behind; macOS frees it once Bluetooth restarts. Keep trying.
            NSLog("Myna Bluetooth: can't open a channel (%@); retrying", error!.localizedDescription)
            return DispatchQueue.main.asyncAfter(deadline: .now() + 60) {
                if peripheral.state == .poweredOn && self.psm == nil { peripheral.publishL2CAPChannel(withEncryption: false) }
            }
        }
        self.psm = psm
        let psmValue = CBMutableCharacteristic(type: CBUUID(string: CBUUIDL2CAPPSMCharacteristicString), properties: .read,
                                               value: Data([UInt8(psm & 0xff), UInt8(psm >> 8)]), permissions: .readable)
        let service = CBMutableService(type: CBUUID(string: Pairing.macID), primary: true)
        service.characteristics = [psmValue]
        peripheral.removeAllServices()
        peripheral.add(service)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        guard error == nil else { return }
        peripheral.stopAdvertising()
        peripheral.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [service.uuid]])
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didOpen channel: CBL2CAPChannel?, error: Error?) {
        guard let channel, error == nil, let input = channel.inputStream, let output = channel.outputStream else { return }
        let bridge = Bridge(channel, input, output) { [weak self] gone in self?.bridges.removeAll { $0 === gone } }
        bridges.append(bridge)
        bridge.start()
    }

    /// Copies bytes between one L2CAP channel and a TCP connection to the phone listener. Runs on the main thread.
    private final class Bridge: NSObject, StreamDelegate {
        private let channel: CBL2CAPChannel // the streams stop working once the channel is released
        private let input: InputStream
        private let output: OutputStream
        private let tcp = NWConnection(host: "127.0.0.1", port: NWEndpoint.Port(rawValue: Pairing.port)!, using: .tcp)
        private var toPhone = Data()
        private var reading = false
        private var closed = false
        private let gone: (Bridge) -> Void

        init(_ channel: CBL2CAPChannel, _ input: InputStream, _ output: OutputStream, gone: @escaping (Bridge) -> Void) {
            self.channel = channel
            self.input = input
            self.output = output
            self.gone = gone
        }

        func start() {
            for stream in [input as Stream, output] {
                stream.delegate = self
                stream.schedule(in: .main, forMode: .common)
                stream.open()
            }
            tcp.stateUpdateHandler = { [weak self] state in
                switch state {
                case .failed, .cancelled: self?.close()
                default: break
                }
            }
            tcp.start(queue: .main)
            readFromMac()
        }

        private func readFromMac() {
            // Stop reading while Bluetooth is behind, so a camera stream can't pile up here.
            guard !reading, !closed, toPhone.count < 1 << 20 else { return }
            reading = true
            tcp.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] data, _, isComplete, error in
                guard let self else { return }
                self.reading = false
                if let data { self.toPhone += data; self.writeToPhone() }
                if isComplete || error != nil { return self.close() }
                self.readFromMac()
            }
        }

        private func writeToPhone() {
            while !toPhone.isEmpty && output.hasSpaceAvailable {
                let written = toPhone.withUnsafeBytes { output.write($0.bindMemory(to: UInt8.self).baseAddress!, maxLength: toPhone.count) }
                guard written > 0 else { break }
                toPhone.removeFirst(written)
            }
            readFromMac()
        }

        func stream(_ stream: Stream, handle event: Stream.Event) {
            switch event {
            case .hasBytesAvailable:
                // Drain it all: the stream won't signal again for bytes already waiting, and the phone stalls.
                var buffer = [UInt8](repeating: 0, count: 65536)
                while input.hasBytesAvailable {
                    let count = input.read(&buffer, maxLength: buffer.count)
                    guard count > 0 else { break }
                    tcp.send(content: Data(buffer[0..<count]), completion: .idempotent)
                }
            case .hasSpaceAvailable: writeToPhone()
            case .errorOccurred, .endEncountered: close()
            default: break
            }
        }

        private func close() {
            guard !closed else { return }
            closed = true
            for stream in [input as Stream, output] {
                stream.close()
                stream.remove(from: .main, forMode: .common)
            }
            tcp.cancel()
            gone(self)
        }
    }
}
