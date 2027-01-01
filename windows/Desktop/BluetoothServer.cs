using System.IO;
using Windows.Devices.Bluetooth.Rfcomm;
using Windows.Networking.Sockets;
using Windows.Storage.Streams;

namespace UltimateRemote;

internal sealed class BluetoothServer : IDisposable
{
    private readonly StreamSocketListener listener = new();
    private RfcommServiceProvider? provider;
    private readonly object gate = new();

    public async Task Start(Action<Stream> admit, CancellationToken token)
    {
        var id = RfcommServiceId.FromUuid(new Guid("2f1e15f4-4d7b-4e31-af61-cf3ac6f3eb26"));
        var service = await RfcommServiceProvider.CreateAsync(id);
        if (service == null) throw new IOException("No RFCOMM adapter.");
        listener.ConnectionReceived += (_, args) => {
            try { admit(new Duplex(args.Socket)); } catch { args.Socket.Dispose(); }
        };
        await listener.BindServiceNameAsync(id.AsString(), SocketProtectionLevel.BluetoothEncryptionWithAuthentication);
        lock (gate) {
            token.ThrowIfCancellationRequested();
            provider = service;
            using var name = new DataWriter();
            name.WriteByte(0x25); // SDP TextString, 8 bit length
            const string label = "Ultimate PC Remote";
            name.WriteByte((byte)label.Length);
            name.WriteString(label);
            service.SdpRawAttributes.Add(0x0100, name.DetachBuffer());
            service.StartAdvertising(listener, false);
        }
    }

    public void Dispose()
    {
        lock (gate) {
            try { provider?.StopAdvertising(); } catch { }
            listener.Dispose();
        }
    }

    private sealed class Duplex(StreamSocket socket) : Stream
    {
        private readonly Stream incoming = socket.InputStream.AsStreamForRead(0);
        private readonly Stream outgoing = socket.OutputStream.AsStreamForWrite(0);
        public override bool CanRead => true;
        public override bool CanWrite => true;
        public override bool CanSeek => false;
        public override long Length => throw new NotSupportedException();
        public override long Position {get => throw new NotSupportedException(); set => throw new NotSupportedException();}
        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
        public override void SetLength(long value) => throw new NotSupportedException();
        public override void Flush() => outgoing.Flush();
        public override Task FlushAsync(CancellationToken t) => outgoing.FlushAsync(t);
        public override int Read(byte[] b, int i, int n) => incoming.Read(b,i,n);
        public override ValueTask<int> ReadAsync(Memory<byte> b, CancellationToken t = default) => incoming.ReadAsync(b,t);
        public override void Write(byte[] b, int i, int n) => outgoing.Write(b,i,n);
        public override ValueTask WriteAsync(ReadOnlyMemory<byte> b, CancellationToken t = default) => outgoing.WriteAsync(b,t);
        protected override void Dispose(bool disposing)
        {
            if (disposing) socket.Dispose();
            base.Dispose(disposing);
        }
    }
}
