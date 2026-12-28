package id.jawa.protocol.connection;

import id.jawa.domain.model.WaConstants;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class FrameSocketTest {

    @Test
    void maxSizeFrameWithHeaderDoesNotOverflow() throws Exception {
        FrameSocket socket = new FrameSocket();
        int len = WaConstants.FRAME_MAX_SIZE;
        byte[] chunk = new byte[3 + len];
        chunk[0] = (byte) ((len >> 16) & 0xFF);
        chunk[1] = (byte) ((len >> 8) & 0xFF);
        chunk[2] = (byte) (len & 0xFF);
        Arrays.fill(chunk, 3, chunk.length, (byte) 7);
        socket.appendAndDispatch(chunk);
        byte[] frame = socket.receive(1000);
        assertThat(frame).hasSize(len);
        assertThat(frame[0]).isEqualTo((byte) 7);
        assertThat(frame[len - 1]).isEqualTo((byte) 7);
    }

    @Test
    void multipleFramesInOneChunkDispatch() throws Exception {
        FrameSocket socket = new FrameSocket();
        socket.appendAndDispatch(new byte[]{0, 0, 2, 1, 2, 0, 0, 1, 3});
        assertThat(socket.receive(1000)).containsExactly((byte) 1, (byte) 2);
        assertThat(socket.receive(1000)).containsExactly((byte) 3);
    }
}
