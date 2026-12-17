import json
import logging
import os
import subprocess
import tempfile
import threading
import time
import uuid
from dataclasses import dataclass
from pathlib import Path


QUEUE_KEY = "queue:song-analysis"
PROCESSING_QUEUE_KEY = "queue:song-analysis:processing"
DEAD_LETTER_QUEUE_KEY = "queue:song-analysis:dead"
Tier = tuple[str, str, int]
TIERS: tuple[Tier, ...] = (
    ("96k", "96k", 96000),
    ("160k", "160k", 160000),
    ("320k", "320k", 320000),
)

logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
logger = logging.getLogger("transcoding-worker")


@dataclass(frozen=True)
class Settings:
    redis_url: str
    database_host: str
    database_name: str
    database_user: str
    database_password: str
    bucket_name: str
    aws_region: str
    public_base_url: str
    ffmpeg_timeout_seconds: int = 300
    lease_seconds: int = 900
    max_transient_attempts: int = 3
    retry_backoff_seconds: float = 2.0


def build_master_playlist(tiers: tuple[Tier, ...] = TIERS) -> str:
    lines = ["#EXTM3U", "#EXT-X-VERSION:3"]
    for folder, _, bandwidth in tiers:
        lines.extend(
            [
                f"#EXT-X-STREAM-INF:BANDWIDTH={bandwidth},CODECS=\"mp4a.40.34\"",
                f"{folder}/index.m3u8",
            ]
        )
    return "\n".join(lines) + "\n"


def get_source_bitrate_kbps(source: Path, timeout_seconds: int = 300) -> int:
    result = subprocess.run(
        [
            "ffprobe",
            "-v",
            "error",
            "-show_entries",
            "stream=codec_type,bit_rate:format=bit_rate",
            "-of",
            "json",
            str(source),
        ],
        capture_output=True,
        text=True,
        check=False,
        timeout=timeout_seconds,
    )
    if result.returncode != 0:
        raise RuntimeError(f"ffprobe failed: {result.stderr[-1000:]}")

    try:
        info = json.loads(result.stdout)
    except json.JSONDecodeError as error:
        raise RuntimeError("ffprobe returned invalid metadata.") from error

    audio_stream = next(
        (
            stream
            for stream in info.get("streams", [])
            if stream.get("codec_type") == "audio"
        ),
        None,
    )
    if audio_stream is None:
        raise ValueError("The uploaded file does not contain an audio stream.")

    format_info = info.get("format") or {}
    raw_bps = audio_stream.get("bit_rate") or format_info.get("bit_rate")
    try:
        bitrate_kbps = int(raw_bps) // 1000
    except (TypeError, ValueError):
        bitrate_kbps = int(TIERS[-1][1].removesuffix("k"))
        logger.warning(
            "Could not determine source bitrate for %s; using the highest tier",
            source.name,
        )
    return bitrate_kbps


def select_tiers(source_bitrate_kbps: int) -> tuple[Tier, ...]:
    eligible_tiers = tuple(
        tier
        for tier in TIERS
        if int(tier[1].removesuffix("k")) <= source_bitrate_kbps
    )
    return eligible_tiers or (TIERS[0],)


def content_type_for(path: Path) -> str:
    if path.suffix == ".m3u8":
        return "application/vnd.apple.mpegurl"
    if path.suffix == ".ts":
        return "video/mp2t"
    raise ValueError(f"Unsupported transcoded output file: {path.name}")


def output_key(song_id: int, relative_path: Path) -> str:
    return f"processed/{song_id}/{relative_path.as_posix()}"


def database_connection(settings: Settings):
    import psycopg

    return psycopg.connect(
        host=settings.database_host,
        dbname=settings.database_name,
        user=settings.database_user,
        password=settings.database_password,
    )


def set_processing(settings: Settings, song_id: int) -> str | None:
    with database_connection(settings) as connection:
        with connection.cursor() as cursor:
            token = str(uuid.uuid4())
            cursor.execute(
                """
                UPDATE songs
                SET status = 'PROCESSING',
                    manifest_url = NULL,
                    failure_reason = NULL,
                    processing_started_at = NOW(),
                    processing_token = %s,
                    processing_attempts = processing_attempts + 1
                WHERE id = %s AND status = 'PENDING'
                """,
                (token, song_id),
            )
            return token if cursor.rowcount == 1 else None


def renew_processing_lease(
    settings: Settings, song_id: int, processing_token: str
) -> bool:
    with database_connection(settings) as connection:
        with connection.cursor() as cursor:
            cursor.execute(
                """
                UPDATE songs
                SET processing_started_at = NOW()
                WHERE id = %s
                  AND status = 'PROCESSING'
                  AND processing_token = %s
                """,
                (song_id, processing_token),
            )
            return cursor.rowcount == 1


def set_ready(
    settings: Settings, song_id: int, manifest_url: str, processing_token: str
) -> bool:
    with database_connection(settings) as connection:
        with connection.cursor() as cursor:
            cursor.execute(
                """
                UPDATE songs
                SET status = 'READY',
                    manifest_url = %s,
                    failure_reason = NULL,
                    processing_started_at = NULL,
                    processing_token = NULL
                WHERE id = %s
                  AND status = 'PROCESSING'
                  AND processing_token = %s
                """,
                (manifest_url, song_id, processing_token),
            )
            return cursor.rowcount == 1


def set_failed(
    settings: Settings, song_id: int, error: Exception, processing_token: str
) -> bool:
    with database_connection(settings) as connection:
        with connection.cursor() as cursor:
            cursor.execute(
                """
                UPDATE songs
                SET status = 'FAILED',
                    failure_reason = %s,
                    processing_started_at = NULL,
                    processing_token = NULL
                WHERE id = %s
                  AND status = 'PROCESSING'
                  AND processing_token = %s
                """,
                (str(error)[:500], song_id, processing_token),
            )
            return cursor.rowcount == 1


def transcode(source: Path, output_dir: Path, timeout_seconds: int = 300) -> None:
    source_bitrate_kbps = get_source_bitrate_kbps(source, timeout_seconds)
    tiers = select_tiers(source_bitrate_kbps)
    logger.info(
        "Source bitrate is approximately %s kbps; generating %s",
        source_bitrate_kbps,
        ", ".join(tier[0] for tier in tiers),
    )
    for folder, bitrate, _ in tiers:
        tier_dir = output_dir / folder
        tier_dir.mkdir(parents=True, exist_ok=True)
        command = [
            "ffmpeg",
            "-hide_banner",
            "-loglevel",
            "error",
            "-y",
            "-i",
            str(source),
            "-vn",
            "-c:a",
            "libmp3lame",
            "-b:a",
            bitrate,
            "-ar",
            "44100",
            "-f",
            "hls",
            "-hls_time",
            "4",
            "-hls_list_size",
            "0",
            "-hls_playlist_type",
            "vod",
            "-hls_segment_type",
            "mpegts",
            "-hls_flags",
            "independent_segments",
            "-hls_segment_filename",
            str(tier_dir / "chunk_%03d.ts"),
            str(tier_dir / "index.m3u8"),
        ]
        result = subprocess.run(
            command,
            capture_output=True,
            text=True,
            check=False,
            timeout=timeout_seconds,
        )
        if result.returncode != 0:
            raise RuntimeError(
                f"FFmpeg failed for {folder}: {result.stderr[-1000:]}"
            )

    (output_dir / "master.m3u8").write_text(
        build_master_playlist(tiers), encoding="utf-8"
    )


def upload_outputs(s3_client, bucket_name: str, song_id: int, output_dir: Path) -> None:
    for path in sorted(output_dir.rglob("*")):
        if not path.is_file():
            continue
        relative_path = path.relative_to(output_dir)
        s3_client.upload_file(
            str(path),
            bucket_name,
            output_key(song_id, relative_path),
            ExtraArgs={
                "ContentType": content_type_for(path),
            },
        )


def manifest_url(settings: Settings, song_id: int) -> str:
    return f"{settings.public_base_url.rstrip('/')}/processed/{song_id}/master.m3u8"


def process_job(job: dict, settings: Settings, s3_client) -> None:
    song_id = job.get("song_id")
    source_key = job.get("s3_key")
    if not isinstance(song_id, int) or song_id <= 0 or not isinstance(source_key, str):
        raise ValueError("Queue job must contain a positive song_id and s3_key")

    processing_token = set_processing(settings, song_id)
    if processing_token is None:
        logger.info("Song %s is not pending; skipping duplicate job", song_id)
        return

    for attempt in range(1, settings.max_transient_attempts + 1):
        try:
            with tempfile.TemporaryDirectory(prefix=f"song-{song_id}-") as temp_dir:
                work_dir = Path(temp_dir)
                source = work_dir / "original"
                output_dir = work_dir / "processed"
                output_dir.mkdir()
                s3_client.download_file(
                    settings.bucket_name, source_key, str(source)
                )
                transcode(source, output_dir, settings.ffmpeg_timeout_seconds)
                upload_outputs(
                    s3_client, settings.bucket_name, song_id, output_dir
                )
            if not renew_processing_lease(
                settings, song_id, processing_token
            ):
                logger.warning(
                    "Lease expired or changed before Song %s could become READY",
                    song_id,
                )
                return
            if not set_ready(
                settings,
                song_id,
                manifest_url(settings, song_id),
                processing_token,
            ):
                logger.warning(
                    "Lease expired or changed before Song %s could become READY",
                    song_id,
                )
                return
            logger.info("Song %s transcoding completed", song_id)
            return
        except ValueError as error:
            if not set_failed(settings, song_id, error, processing_token):
                logger.warning(
                    "Lease expired or changed before permanent failure for song %s could be recorded",
                    song_id,
                )
                return
            logger.error("Permanent processing failure for song %s: %s", song_id, error)
            raise
        except Exception as error:
            if attempt >= settings.max_transient_attempts:
                if not set_failed(settings, song_id, error, processing_token):
                    logger.warning(
                        "Lease expired or changed before failure for song %s could be recorded",
                        song_id,
                    )
                    return
                logger.exception(
                    "Song %s exhausted transient retries", song_id
                )
                raise
            renew_processing_lease(settings, song_id, processing_token)
            delay = settings.retry_backoff_seconds * (2 ** (attempt - 1))
            logger.warning(
                "Transient failure for song %s (attempt %s/%s); retrying in %.1fs",
                song_id,
                attempt,
                settings.max_transient_attempts,
                delay,
            )
            time.sleep(delay)


def load_settings() -> Settings:
    bucket_name = os.environ["AWS_BUCKET_NAME"]
    aws_region = os.environ["AWS_REGION"]
    public_base_url = os.getenv("S3_PUBLIC_BASE_URL")
    if not public_base_url:
        public_base_url = f"https://{bucket_name}.s3.{aws_region}.amazonaws.com"
    return Settings(
        redis_url=os.getenv("REDIS_URL", "redis://redis:6379/0"),
        database_host=os.getenv("DATABASE_HOST", "postgres"),
        database_name=os.getenv("DATABASE_NAME", "sandinify"),
        database_user=os.getenv("DATABASE_USER", "postgres"),
        database_password=os.environ["DATABASE_PASSWORD"],
        bucket_name=bucket_name,
        aws_region=aws_region,
        public_base_url=public_base_url,
        ffmpeg_timeout_seconds=int(
            os.getenv("FFMPEG_TIMEOUT_SECONDS", "300")
        ),
        lease_seconds=int(os.getenv("JOB_LEASE_SECONDS", "900")),
        max_transient_attempts=int(
            os.getenv("MAX_TRANSIENT_ATTEMPTS", "3")
        ),
        retry_backoff_seconds=float(
            os.getenv("RETRY_BACKOFF_SECONDS", "2")
        ),
    )


def run_worker(redis_client, s3_client, settings: Settings) -> None:
    while True:
        raw_job = redis_client.brpoplpush(QUEUE_KEY, PROCESSING_QUEUE_KEY, timeout=5)
        if raw_job is None:
            continue
        try:
            job = json.loads(raw_job)
            if not isinstance(job, dict):
                raise TypeError("Queue job must be a JSON object")
            song_id = job.get("song_id")
            source_key = job.get("s3_key")
            if (
                type(song_id) is not int
                or song_id <= 0
                or not isinstance(source_key, str)
                or not source_key.strip()
            ):
                raise ValueError("Queue job must contain a positive song_id and s3_key")
        except (json.JSONDecodeError, TypeError, ValueError) as error:
            logger.error("Discarding invalid queue job: %s", error)
            redis_client.lpush(DEAD_LETTER_QUEUE_KEY, raw_job)
            redis_client.lrem(PROCESSING_QUEUE_KEY, 1, raw_job)
            continue
        try:
            process_job(job, settings, s3_client)
        except ValueError as error:
            logger.error("Moving unprocessable job to dead-letter queue: %s", error)
            redis_client.lpush(DEAD_LETTER_QUEUE_KEY, raw_job)
            redis_client.lrem(PROCESSING_QUEUE_KEY, 1, raw_job)
            continue
        except Exception as error:
            logger.exception(
                "Moving exhausted/transient-failure job to dead-letter queue: %s",
                error,
            )
            redis_client.lpush(DEAD_LETTER_QUEUE_KEY, raw_job)
            redis_client.lrem(PROCESSING_QUEUE_KEY, 1, raw_job)
            continue
        redis_client.lrem(PROCESSING_QUEUE_KEY, 1, raw_job)


def reset_stale_processing_jobs(settings: Settings) -> list[int]:
    with database_connection(settings) as connection:
        with connection.cursor() as cursor:
            cursor.execute(
                """
                UPDATE songs
                SET status = 'PENDING',
                    manifest_url = NULL,
                    processing_started_at = NULL,
                    processing_token = NULL
                WHERE status = 'PROCESSING'
                  AND processing_started_at IS NOT NULL
                  AND processing_started_at <
                      NOW() - (%s * INTERVAL '1 second')
                RETURNING id
                """,
                (settings.lease_seconds,),
            )
            return [row[0] for row in cursor.fetchall()]


def requeue_stale_jobs(redis_client, settings: Settings) -> None:
    stale_song_ids = set(reset_stale_processing_jobs(settings))
    if not stale_song_ids:
        return

    raw_jobs = redis_client.lrange(PROCESSING_QUEUE_KEY, 0, -1)
    for raw_job in raw_jobs:
        try:
            job = json.loads(raw_job)
            song_id = job.get("song_id") if isinstance(job, dict) else None
        except json.JSONDecodeError:
            continue
        if song_id not in stale_song_ids:
            continue
        redis_client.lrem(PROCESSING_QUEUE_KEY, 1, raw_job)
        redis_client.lpush(QUEUE_KEY, raw_job)
        logger.warning(
            "Lease expired for song %s; requeued unfinished transcoding job",
            song_id,
        )


def recover_in_flight_jobs(redis_client, settings: Settings | None = None) -> None:
    if settings is not None:
        requeue_stale_jobs(redis_client, settings)
        return
    while redis_client.execute_command(
        "RPOPLPUSH", PROCESSING_QUEUE_KEY, QUEUE_KEY
    ):
        logger.warning("Requeued an unfinished transcoding job")


def sweep_stale_jobs(redis_client, settings: Settings) -> None:
    while True:
        try:
            requeue_stale_jobs(redis_client, settings)
        except Exception:
            logger.exception("Could not sweep expired transcoding leases")
        time.sleep(max(1, min(30, settings.lease_seconds)))


def main() -> None:
    import boto3
    import redis

    settings = load_settings()
    redis_client = redis.Redis.from_url(settings.redis_url, decode_responses=True)
    s3_client = boto3.client("s3", region_name=settings.aws_region)
    recover_in_flight_jobs(redis_client, settings)
    sweeper = threading.Thread(
        target=sweep_stale_jobs,
        args=(redis_client, settings),
        name="job-lease-sweeper",
        daemon=True,
    )
    sweeper.start()
    run_worker(redis_client, s3_client, settings)


if __name__ == "__main__":
    main()
