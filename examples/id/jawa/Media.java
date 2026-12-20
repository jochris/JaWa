package id.jawa;

import id.jawa.client.JaWaClient;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Send image, document, and sticker media from local files.
 * Usage: Media [session] <chatJid> <imagePath> [documentPath] [stickerWebp]
 */
public final class Media {
    public static void main(String[] args) throws Exception {
        String chat = ExampleSupport.arg(args, 1, null);
        String image = ExampleSupport.arg(args, 2, null);
        if (chat == null || image == null) {
            throw new IllegalArgumentException("chatJid and imagePath required");
        }
        JaWaClient client = ExampleSupport.client(args);
        client.listener(new JaWaClient.Listener() {
            @Override public void onConnected() {
                try {
                    client.sendImage(chat, Files.readAllBytes(Path.of(image)),
                        "image/jpeg", "JaWa image");
                    String document = ExampleSupport.arg(args, 3, null);
                    if (document != null) {
                        client.sendDocument(chat,
                            Files.readAllBytes(Path.of(document)),
                            "application/pdf", Path.of(document).getFileName().toString(),
                            "JaWa document");
                    }
                    String sticker = ExampleSupport.arg(args, 4, null);
                    if (sticker != null) {
                        client.sendSticker(chat,
                            Files.readAllBytes(Path.of(sticker)));
                    }
                } catch (Exception e) {
                    System.err.println("media failed: " + e);
                }
            }
        });
        client.connect();
        client.join();
    }
}
