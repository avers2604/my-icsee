package myicsee.app.camera;

import java.util.Objects;

/**
 * Two independent camera features. Never assume that DetectTrack filters out other objects.
 * One user confirmation authorizes a single change. No motor commands or automatic retries.
 */
final class PersonTracking {
    interface Port {
        Object read(int seq, DvripSmartField field) throws Exception;
        boolean write(int seq, DvripSmartField field, Object original, int expected, int target) throws Exception;
    }

    enum Action { READ, ENABLE_HUMAN, START, STOP }
    enum Result { OBSERVED, VERIFIED, CONFLICT, UNCERTAIN }
    static final class State {
        final Integer human, tracking;
        final Result result;

        State(Integer human, Integer tracking, Result result) {
            this.human = human;
            this.tracking = tracking;
            this.result = result;
        }

        Action next() {
            if (result == Result.UNCERTAIN || result == Result.CONFLICT) return Action.READ;
            if (Integer.valueOf(1).equals(tracking)) return Action.STOP;
            if (human == null || tracking == null) return Action.READ;
            return human == 0 ? Action.ENABLE_HUMAN : Action.START;
        }
    }

    private static final DvripSmartField HUMAN = DvripSmartField.HUMAN;
    private static final DvripSmartField TRACK = DvripSmartField.TRACKING;
    private static State unknown(Result result) { return new State(null, null, result); }

    static State run(Port port, State shown, Action action) throws Exception {
        if (action != Action.READ && (shown == null || shown.next() != action)) return unknown(Result.CONFLICT);
        // Keep a stop independent from a human section that may be unavailable.
        if (action == Action.STOP) return stop(port);
        Object human = port.read(1, HUMAN);
        Object track = port.read(2, TRACK);
        State fresh = new State(HUMAN.read(human), TRACK.read(track), Result.OBSERVED);
        if (action == Action.READ) return fresh;
        if (action != fresh.next() || !Objects.equals(shown.tracking, fresh.tracking)
                || !Objects.equals(shown.human, fresh.human)) return unknown(Result.CONFLICT);
        boolean detect = action == Action.ENABLE_HUMAN;
        try {
            if (!port.write(3, detect ? HUMAN : TRACK, detect ? human : track, 0, 1))
                return unknown(Result.UNCERTAIN);
            Integer seenHuman = HUMAN.read(port.read(4, HUMAN));
            Integer seenTrack = TRACK.read(port.read(5, TRACK));
            if (!Integer.valueOf(1).equals(seenHuman) || !Integer.valueOf(detect ? 0 : 1).equals(seenTrack))
                return unknown(Result.UNCERTAIN);
            return new State(seenHuman, seenTrack, Result.VERIFIED);
        } catch (Exception lostReply) {
            return unknown(Result.UNCERTAIN);
        }
    }

    private static State stop(Port port) throws Exception {
        Object track = port.read(1, TRACK);
        if (!Integer.valueOf(1).equals(TRACK.read(track))) return unknown(Result.CONFLICT);
        try {
            if (!port.write(2, TRACK, track, 1, 0)) return unknown(Result.UNCERTAIN);
            if (!Integer.valueOf(0).equals(TRACK.read(port.read(3, TRACK)))) return unknown(Result.UNCERTAIN);
            return new State(null, 0, Result.VERIFIED);
        } catch (Exception lostReply) {
            return unknown(Result.UNCERTAIN);
        }
    }
}
