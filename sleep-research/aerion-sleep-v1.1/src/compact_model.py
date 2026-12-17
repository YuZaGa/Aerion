"""Python reference loader/tree-walker/Viterbi for the compact gzipped binary model asset."""
import gzip, struct, math
import numpy as np

MAGIC = b'ASM1'


def _read_fmt(data, pos, fmt):
    sz = struct.calcsize(fmt)
    vals = struct.unpack_from(fmt, data, pos)
    return vals, pos + sz


class CompactModel:
    def __init__(self, path):
        with gzip.open(path, 'rb') as f:
            data = f.read()
        pos = 0
        assert data[pos:pos + 4] == MAGIC, 'bad magic'
        pos += 4
        (version, num_features, num_classes, epoch_seconds) = struct.unpack_from('>iiii', data, pos); pos += 16
        assert version == 1
        (self.lambda_,) = struct.unpack_from('>d', data, pos); pos += 8
        n = num_classes * num_classes
        self.transition = np.frombuffer(data, dtype='>f8', count=n, offset=pos).reshape(num_classes, num_classes).astype(np.float64); pos += 8 * n
        def read_str():
            nonlocal pos
            (ln,) = struct.unpack_from('>H', data, pos); pos += 2
            s = data[pos:pos + ln].decode('utf-8'); pos += ln
            return s
        self.class_names = [read_str() for _ in range(num_classes)]
        self.class_codes = list(struct.unpack_from(f'>{num_classes}i', data, pos)); pos += 4 * num_classes
        self.feature_names = [read_str() for _ in range(num_features)]
        (num_trees,) = struct.unpack_from('>i', data, pos); pos += 4
        self.tree_classes = np.frombuffer(data, dtype=np.int8, count=num_trees, offset=pos).astype(np.int16).copy(); pos += num_trees
        self.tree_offsets = np.frombuffer(data, dtype='>i4', count=num_trees + 1, offset=pos).astype(np.int64).copy(); pos += 4 * (num_trees + 1)
        total = int(self.tree_offsets[-1])
        self.node_feature = np.frombuffer(data, dtype=np.int8, count=total, offset=pos).astype(np.int16).copy(); pos += total
        self.node_left = np.frombuffer(data, dtype=np.uint8, count=total, offset=pos).astype(np.int16).copy(); pos += total
        self.node_right = np.frombuffer(data, dtype=np.uint8, count=total, offset=pos).astype(np.int16).copy(); pos += total
        self.node_flags = np.frombuffer(data, dtype=np.uint8, count=total, offset=pos).astype(np.int16).copy(); pos += total
        self.node_threshold = np.zeros(total, dtype=np.float64)
        self.node_leaf = np.zeros(total, dtype=np.float32)
        for _i in range(total):
            if self.node_feature[_i] < 0:
                self.node_leaf[_i] = struct.unpack_from('>f', data, pos)[0]; pos += 4
            else:
                self.node_threshold[_i] = struct.unpack_from('>d', data, pos)[0]; pos += 8
        assert pos == len(data), (pos, len(data))
        self.num_features = int(num_features); self.num_classes = int(num_classes); self.epoch_seconds = int(epoch_seconds)
        self.num_trees = int(num_trees)
        self.transition_log = np.log(np.clip(self.transition, 1e-12, 1.0))
        self._nf = self.node_feature.tolist(); self._nl = self.node_left.tolist(); self._nr = self.node_right.tolist()
        self._flg = self.node_flags.tolist(); self._thr = self.node_threshold.tolist(); self._leafv = self.node_leaf.tolist()
        self._offsets = self.tree_offsets.tolist(); self._tcls = self.tree_classes.tolist()

    def predict_epoch_probabilities(self, features):
        x = np.asarray(features, dtype=np.float64)
        assert len(x) == self.num_features
        raw = [0.0] * self.num_classes
        nf = self._nf; nl = self._nl; nr = self._nr
        flg = self._flg; thr = self._thr; leafv = self._leafv
        offsets = self._offsets; tcls = self._tcls
        for t in range(self.num_trees):
            base = offsets[t]; local = 0
            while True:
                node = base + local
                f = nf[node]
                if f < 0:
                    raw[tcls[t]] += leafv[node]
                    break
                v = x[f]
                if math.isnan(v):
                    if flg[node] & 2:
                        go_left = (0.0 <= thr[node])
                    else:
                        go_left = (flg[node] & 1) != 0
                else:
                    go_left = v <= thr[node]
                local = nl[node] if go_left else nr[node]
        m = max(raw)
        ex = [math.exp(r - m) for r in raw]
        s = sum(ex)
        return np.array([e / s for e in ex], dtype=np.float64)

    def predict(self, X):
        return np.stack([self.predict_epoch_probabilities(row) for row in X], axis=0)

    def decode_night_classes(self, epoch_features):
        feats = list(epoch_features)
        n = len(feats)
        C = self.num_classes
        if n == 0: return []
        dp = [[0.0] * C for _ in range(n)]
        back = [[0] * C for _ in range(n)]
        lp0 = np.log(np.clip(self.predict_epoch_probabilities(feats[0]), 1e-12, 1.0))
        for c in range(C): dp[0][c] = float(lp0[c])
        for i in range(1, n):
            p = self.predict_epoch_probabilities(feats[i])
            lp = np.log(np.clip(p, 1e-12, 1.0))
            for c in range(C):
                best = -1e300; bp = 0
                for prev in range(C):
                    sc = dp[i - 1][prev] + self.lambda_ * self.transition_log[prev, c]
                    if sc > best: best = sc; bp = prev
                dp[i][c] = best + float(lp[c]); back[i][c] = bp
        cur = 0
        for c in range(1, C):
            if dp[n - 1][c] > dp[n - 1][cur]: cur = c
        out = [0] * n
        for i in range(n - 1, -1, -1):
            out[i] = cur; cur = back[i][cur]
        return out

    def decode_night_aerion_stages(self, epoch_features):
        return [self.class_codes[c] for c in self.decode_night_classes(epoch_features)]
