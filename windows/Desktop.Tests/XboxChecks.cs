using System.Collections.Concurrent;
using UltimateRemote;

internal static class XboxChecks
{
    private sealed class FakeDevice : IXboxDevice
    {
        public readonly ConcurrentQueue<XboxReport> Sent = new();
        public readonly ConcurrentQueue<int> Threads = new();
        public readonly ManualResetEventSlim Connecting = new(), Entered = new(), Detached = new();
        public ManualResetEventSlim? AttachGate, WriteGate;
        public bool FailAttach, FailSend, FailDispose;
        public int Connections, Disposals;
        private void RecordThread() => Threads.Enqueue(Environment.CurrentManagedThreadId);

        public void Connect()
        {
            RecordThread();
            Interlocked.Increment(ref Connections);
            Connecting.Set();
            AttachGate?.Wait(5000);
            if (FailAttach) throw new XboxUnavailable("No free slot");
        }

        public void Send(XboxReport report)
        {
            RecordThread();
            if (report != default) {
                Entered.Set();
                WriteGate?.Wait(5000);
                if (FailSend) throw new IOException();
            }
            Sent.Enqueue(report);
        }

        public void Dispose()
        {
            RecordThread();
            Interlocked.Increment(ref Disposals);
            Detached.Set();
            if (FailDispose) throw new IOException();
        }
    }

    internal static void Run()
    {
        int count = 0;
        void Require(bool ok, string description)
        {
            if (!ok) throw new Exception(description);
            ++count;
        }
        void Wait(Func<bool> done, string description) =>
            Require(SpinWait.SpinUntil(done, 3000), description);
        static XboxReport Buttons(int value) => XboxReport.FromPhone(value,0,0,0,0,0,0);

        int[] bits = [0x10,0x20,0x1000,0x2000,0x4000,0x8000,1,2,4,8,0x100,0x200,0x40,0x80];
        for (int mask = 0; mask < 16384; ++mask) {
            int expected = 0;
            for (int bit = 0; bit < 14; ++bit) if ((mask & (1 << bit)) != 0) expected |= bits[bit];
            Require(Buttons(mask).Buttons == expected, "Windows gamepad to XUSB mask");
        }
        Require(Buttons(0) == default, "neutral report");
        Require(XboxReport.FromPhone(4,-1,1,-.5f,.5f,0,1) ==
            new XboxReport(0x1000,-32768,32767,-16384,16384,0,255), "stick endpoints, axes and triggers");
        Require(XboxReport.FromPhone(0,.25f,-.25f,0,0,.5f,.25f) ==
            new XboxReport(0,8192,-8192,0,0,128,64), "analog rounding");
        Require(XboxReport.FromPhone(0,2,-2,0,0,3,-1) ==
            new XboxReport(0,32767,-32768,0,0,255,0), "saturating conversion");
        var a = Buttons(4);
        var b = Buttons(8);
        var normal = new FakeDevice();
        using (var worker = new XboxWorker(() => normal)) {
            worker.Send(a);
            worker.Start();
            worker.Start();
            Wait(() => worker.Status.Contains("connected via"), "ready status");
            worker.Send(a);
            worker.Send(b);
            Wait(() => normal.Sent.Count == 3, "ordered updates");
            worker.Neutral();
            Wait(() => normal.Sent.Count == 4, "release delivered");
            Require(!normal.Detached.IsSet, "neutral keeps controller attached");
            worker.Send(b);
            Wait(() => normal.Sent.Count == 5, "resume on same device");
            worker.Stop();
            worker.Send(a);
            Wait(() => normal.Detached.IsSet, "release on disconnect");
            Require(normal.Sent.SequenceEqual([default,a,b,default,b,default]), "neutral before detach");
            Require(normal.Connections == 1 && normal.Disposals == 1, "single target per session");
            Require(normal.Threads.Distinct().Count() == 1 && normal.Threads.First() != Environment.CurrentManagedThreadId,
                "serialized calls outside session thread");
        }

        // Driver latency cannot block the host. A stale session must never
        // feed a newer target or override its status when attachment resumes.
        using var attachGate = new ManualResetEventSlim(false);
        var late = new FakeDevice { AttachGate = attachGate };
        var current = new FakeDevice();
        var targets = new Queue<FakeDevice>([late, current]);
        using (var worker = new XboxWorker(() => targets.Dequeue())) {
            worker.Start();
            Wait(() => late.Connecting.IsSet, "blocked connect entered");
            worker.Send(a);
            worker.Stop();
            worker.Start();
            worker.Send(b);
            Require(!late.Detached.IsSet && !current.Connecting.IsSet, "serialized hotplug without waiting on caller");
            attachGate.Set();
            Wait(() => current.Sent.Contains(b), "current target receives fresh input");
            Require(late.Detached.IsSet && late.Sent.All(x => x == default), "old queued input discarded");
            Require(!current.Sent.Contains(a), "no replay across sessions");
        }
        Wait(() => current.Detached.IsSet, "dispose signals teardown");
        Require(current.Sent.Last() == default, "teardown neutralizes held controller");

        using var writeGate = new ManualResetEventSlim(false);
        var blocked = new FakeDevice { WriteGate = writeGate };
        using (var worker = new XboxWorker(() => blocked)) {
            worker.Start();
            worker.Send(a);
            Wait(() => blocked.Entered.IsSet, "blocked write entered");
            for (int i = 0; i < 2048; ++i) worker.Send(b);
            worker.Neutral();
            writeGate.Set();
            Wait(() => blocked.Sent.Count >= 3, "priority release delivered");
            Require(blocked.Sent.SequenceEqual([default, a, default]), "neutral flushes queued states");
            worker.Stop();
        }
        Wait(() => blocked.Detached.IsSet, "blocked target disposed");

        var failed = new FakeDevice { FailAttach = true, FailDispose = true };
        var lost = new FakeDevice { FailSend = true };
        var retry = new FakeDevice();
        targets = new Queue<FakeDevice>([failed, lost, retry]);
        using (var worker = new XboxWorker(() => targets.Dequeue())) {
            worker.Start();
            Wait(() => failed.Detached.IsSet, "partial attach disposed");
            Require(worker.Status == "No free slot", "specific setup error");
            worker.Send(a);
            Require(failed.Sent.IsEmpty, "no input to failed target");
            worker.Stop();
            worker.Start();
            worker.Send(a);
            Wait(() => lost.Detached.IsSet, "unplug on send failure");
            Require(lost.Sent.SequenceEqual([default, default]), "neutral after failed update");
            Require(worker.Status.Contains("input failed"), "lost driver reported");
            worker.Stop();
            worker.Start();
            worker.Send(b);
            Wait(() => retry.Sent.Contains(b), "new client after driver failure");
        }
        Wait(() => retry.Detached.IsSet, "retry disposed");
        // An existing pad can keep moving and detach during another phone's
        // slow enumeration. A third phone cannot race the pending slot probe.
        using var hotplug = new ManualResetEventSlim(false);
        var first = new FakeDevice();
        var second = new FakeDevice { AttachGate = hotplug };
        var third = new FakeDevice();
        using (var one = new XboxWorker(() => first))
        using (var two = new XboxWorker(() => second))
        using (var three = new XboxWorker(() => third)) {
            one.Start();
            Wait(() => first.Sent.Count > 0, "first phone connected");
            two.Start();
            Wait(() => second.Connecting.IsSet, "second phone enumerating");
            three.Start();
            three.Send(b);
            one.Send(a);
            Wait(() => first.Sent.Contains(a), "first phone still sends during enumeration");
            one.Stop();
            one.Dispose();
            Wait(() => first.Detached.IsSet, "first phone detached independently");
            Require(first.Sent.Last() == default, "first phone released before detach");
            Require(!third.Connecting.IsSet, "slot probe serialized");
            hotplug.Set();
            Wait(() => third.Sent.Contains(b), "third phone got its own target");
            Require(second.Sent.All(x => x == default), "second phone unaffected by other gamepads");
            two.Send(a);
            Wait(() => second.Sent.Contains(a), "second phone active");
            Require(!third.Sent.Contains(a), "independent queues");
        }
        Wait(() => third.Detached.IsSet && second.Detached.IsSet, "all phones released");
        Console.WriteLine($"{count} Xbox conversion and lifecycle checks passed.");
    }
}
