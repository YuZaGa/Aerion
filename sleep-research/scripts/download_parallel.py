"""Parallel HTTP range downloader for large zip files (resumable via completed chunk state)."""
import os, sys, time, json, threading, urllib.request, concurrent.futures

def download(url, out, total, tmp_dir, threads=12, chunk=32*1024*1024):
    os.makedirs(tmp_dir, exist_ok=True)
    state_path = os.path.join(tmp_dir, 'state.json')
    state = {}
    if os.path.exists(state_path):
        try:
            state = json.load(open(state_path))
        except Exception:
            state = {}
    if state.get('url') != url or state.get('total') != total:
        state = {'url': url, 'total': total, 'done': []}
    done = set(state.get('done', []))
    if not os.path.exists(out) or os.path.getsize(out) != total:
        with open(out, 'wb') as f:
            f.truncate(total)
    lock = threading.Lock()
    chunks = []
    for i, start in enumerate(range(0, total, chunk)):
        end = min(total, start + chunk) - 1
        if i not in done:
            chunks.append((i, start, end))
    print(f'chunks total={(total+chunk-1)//chunk} remaining={len(chunks)} bytes_left={sum(e-s+1 for _,s,e in chunks)/1e9:.2f}GB', flush=True)
    t0 = time.time(); bytes0 = sum(e-s+1 for _,s,e in chunks)

    def fetch(item):
        i, start, end = item
        for attempt in range(8):
            try:
                req = urllib.request.Request(url, headers={'Range': f'bytes={start}-{end}', 'User-Agent': 'Mozilla/5.0'})
                with urllib.request.urlopen(req, timeout=120) as r:
                    if r.status not in (200, 206):
                        raise RuntimeError(f'status {r.status}')
                    data = r.read()
                if len(data) != end - start + 1:
                    raise RuntimeError(f'short read {len(data)} != {end-start+1}')
                with open(out, 'r+b') as f:
                    f.seek(start); f.write(data)
                with lock:
                    done.add(i)
                    state['done'] = sorted(done)
                    tmp = state_path + '.tmp'
                    with open(tmp, 'w') as sf:
                        json.dump(state, sf)
                    os.replace(tmp, state_path)
                    elapsed = time.time() - t0
                    got = sum((e-s+1) for j,(_,s,e) in enumerate(all_chunks) if j in done) - (bytes0 - sum((e-s+1) for _,s,e in chunks))
                    print(f'chunk {i} done, {len(done)}/{len(all_chunks)} ({bytes0/1e6:.0f}MB in {elapsed:.0f}s avg {bytes0/elapsed/1e6:.2f}MB/s)', flush=True)
                return True
            except Exception as e:
                print(f'chunk {i} attempt {attempt} error: {e}', flush=True)
                time.sleep(2 + attempt * 2)
        raise RuntimeError(f'chunk {i} failed')

    all_chunks = [(i, s, min(total, s + chunk) - 1) for i, s in enumerate(range(0, total, chunk))]
    with concurrent.futures.ThreadPoolExecutor(threads) as ex:
        list(ex.map(fetch, chunks))
    print('DOWNLOAD_COMPLETE', out, os.path.getsize(out), flush=True)

if __name__ == '__main__':
    url, out, total, tmp_dir = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]
    threads = int(sys.argv[5]) if len(sys.argv) > 5 else 12
    download(url, out, total, tmp_dir, threads=threads)
