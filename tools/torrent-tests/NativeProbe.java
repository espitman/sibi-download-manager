import com.frostwire.jlibtorrent.*;
import com.espitman.sdm.torrent.*;
import com.frostwire.jlibtorrent.swig.settings_pack;
import java.nio.file.Files;
import java.nio.file.Path;

class NativeProbe {
    public static void main(String[] args) throws Exception {
        System.out.println("libtorrent " + LibTorrent.version());
        for (String mode : java.util.List.of("Forced", "Enabled", "Disabled")) {
            var net = TorrentSessionSettings.INSTANCE.settings(new TorrentNetwork(37,mode));
            int policy = mode.equals("Forced") ? 0 : mode.equals("Enabled") ? 1 : 2;
            if (net.connectionsLimit()!=37 ||
                net.getInteger(settings_pack.int_types.in_enc_policy.swigValue())!=policy ||
                net.getInteger(settings_pack.int_types.out_enc_policy.swigValue())!=policy) throw new Exception(mode);
            System.out.println(mode+" settings OK");
        }
        var incoming = new SettingsPack();
        for (boolean allowed : new boolean[]{false, true}) {
            TorrentSessionSettings.INSTANCE.incoming(allowed, incoming);
            if (incoming.getBoolean(settings_pack.bool_types.enable_incoming_tcp.swigValue()) != allowed ||
                incoming.getBoolean(settings_pack.bool_types.enable_incoming_utp.swigValue()) != allowed) {
                throw new Exception("Incoming peer policy mismatch");
            }
        }
        for (String name : args) {
            var settings = new SettingsPack().listenInterfaces("127.0.0.1:0").anonymousMode(true);
            settings.setEnableDht(false);
            settings.setEnableLsd(false);
            var manager = new SessionManager();
            manager.start(new SessionParams(settings));
            try {
                var info = new TorrentInfo(Files.readAllBytes(Path.of(name + ".torrent")));
                var dir = Files.createTempDirectory(Path.of("."), name);
                System.out.println(name + " valid=" + info.isValid() + " private=" + info.isPrivate()
                        + " webSeeds=" + info.webSeeds().size() + " " + info.makeMagnetUri());
                var flags = TorrentFlags.PAUSED;
                var restricted = TorrentFlags.DISABLE_DHT.or_(TorrentFlags.DISABLE_LSD).or_(TorrentFlags.DISABLE_PEX);
                if (info.isPrivate()) flags = flags.or_(restricted);
                manager.download(info, dir.toFile(), null, new Priority[]{Priority.FOUR}, null, flags);
                TorrentHandle handle = null;
                for (int i=0; i<50 && handle==null; i++) {
                    Thread.sleep(100);
                    handle=manager.find(info);
                }
                if (handle == null) throw new Exception("Missing handle");
                handle.unsetFlags(TorrentFlags.AUTO_MANAGED);
                handle.setUploadLimit(32768);
                handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD);
                handle.prioritizeFiles(new Priority[]{Priority.SEVEN});
                handle.resume();
                for (int i=0; i<80 && !handle.status(true).isFinished(); i++) Thread.sleep(100);
                System.out.println("priority=" + handle.filePriority(0) + " rate=" + handle.getUploadLimit()
                    + " discoveryOff=" + handle.flags().and_(restricted).eq(restricted)
                    + " status=" + handle.status(true).state() + " error=" + handle.status(true).errorCode().message());
                if (name.equals("private") && !handle.flags().and_(restricted).eq(restricted))
                    throw new Exception("Private discovery flags");
                if (name.equals("private") || name.equals("webtorrent")) continue;
                if (handle.getUploadLimit()!=32768 || handle.filePriority(0)!=Priority.SEVEN ||
                    !handle.flags().and_(TorrentFlags.SEQUENTIAL_DOWNLOAD).nonZero()) throw new Exception("Transfer settings");
                if (!handle.status(true).isFinished()) throw new Exception("No download");
                handle.flushCache();
                Thread.sleep(400);
                if (Files.mismatch(Path.of("media.mp4"),dir.resolve("media.mp4")) != -1) throw new Exception("Data mismatch");
                var file = new TorrentFile(0,"media.mp4",Files.size(Path.of("media.mp4")));
                var preview = new PreviewSource(handle,info,dir.toFile(),java.util.List.of(file),java.util.Set.of(0));
                var playback = preview.start(0,"phone");
                byte[] sample = new byte[128];
                int n = playback.read(32760,sample,0,128);
                if (n!=8 || !java.util.Arrays.equals(java.util.Arrays.copyOf(sample,n),
                        java.util.Arrays.copyOfRange(Files.readAllBytes(Path.of("media.mp4")),32760,32768)))
                    throw new Exception("Preview crossed a piece");
                playback.close();
                if (preview.active()!=null) throw new Exception("Preview not closed");
                handle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD);
                handle.prioritizeFiles(new Priority[]{Priority.NORMAL});
                handle.forceRecheck();
                Thread.sleep(1200);
                if (!handle.status(true).isFinished() || handle.filePriority(0) != Priority.NORMAL) throw new Exception("Recheck failed");
                System.out.println(name+" byte comparison and recheck OK");
            } finally { manager.stop(); }
        }
    }
}
