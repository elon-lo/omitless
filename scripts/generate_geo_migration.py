"""Generate Flyway V2 SQL migration from QWeather China City List CSV"""

import argparse
import csv
from pathlib import Path

TARGET_MIGRATION_PATH = (
    Path(__file__).resolve().parents[1]
    / "omitless-server"
    / "src"
    / "main"
    / "resources"
    / "db"
    / "migration"
    / "V2__geo_city.sql"
)

HEADER = "-- 国内城市静态数据（整理自和风天气 LocationList），表结构与索引定义见 V1__init.sql\n"


def escape_sql(val: str) -> str:
    """Escape single quotes for SQL string literals"""
    return val.replace("'", "''").strip()


def parse_and_generate(csv_path: Path, output_sql_path: Path, batch_size: int = 500) -> int:
    """Parse QWeather CSV and write Flyway migration SQL with batched INSERTs"""
    if not csv_path.exists():
        raise FileNotFoundError(f"Source CSV not found: {csv_path}")

    records = []
    with open(csv_path, mode="r", encoding="utf-8") as f:
        # First line is version info (e.g. 'China-City-List v202506200,,,,,,,,,,,,,')
        first_line = f.readline()
        reader = csv.DictReader(f)
        for row in reader:
            location_id = row["Location_ID"].strip()
            name_en = row["Location_Name_EN"].strip()
            name_zh = row["Location_Name_ZH"].strip()
            province = row["Adm1_Name_ZH"].strip()
            prefecture = row["Adm2_Name_ZH"].strip()
            timezone = row["Timezone"].strip() or "Asia/Shanghai"
            lat = float(row["Latitude"].strip())
            lon = float(row["Longitude"].strip())
            ad_code = row["AD_code"].strip()

            records.append({
                "ad_code": ad_code,
                "location_id": location_id,
                "name_zh": name_zh,
                "name_en": name_en,
                "province_name": province,
                "prefecture_name": prefecture,
                "latitude": f"{lat:.4f}",
                "longitude": f"{lon:.4f}",
                "timezone": timezone,
            })

    output_sql_path.parent.mkdir(parents=True, exist_ok=True)
    with open(output_sql_path, mode="w", encoding="utf-8", newline="\n") as out:
        out.write(HEADER)
        out.write("\n")

        # Write batched INSERT statements
        for i in range(0, len(records), batch_size):
            batch = records[i:i + batch_size]
            out.write(
                "INSERT INTO geo_city (\n"
                "    ad_code, location_id, name_zh, name_en,\n"
                "    province_name, prefecture_name, latitude, longitude, timezone\n"
                ") VALUES\n"
            )
            value_lines = []
            for r in batch:
                value_lines.append(
                    f"('{escape_sql(r['ad_code'])}', "
                    f"'{escape_sql(r['location_id'])}', "
                    f"'{escape_sql(r['name_zh'])}', "
                    f"'{escape_sql(r['name_en'])}', "
                    f"'{escape_sql(r['province_name'])}', "
                    f"'{escape_sql(r['prefecture_name'])}', "
                    f"{r['latitude']}, {r['longitude']}, "
                    f"'{escape_sql(r['timezone'])}')"
                )
            out.write(",\n".join(value_lines))
            out.write(";\n\n")

    return len(records)


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate geo_city migration script from QWeather CSV.")
    parser.add_argument("--csv", type=Path, required=True, help="Path to QWeather China-City-List-latest.csv")
    parser.add_argument("--out", type=Path, default=TARGET_MIGRATION_PATH, help="Output V2__geo_city.sql path")
    args = parser.parse_args()

    count = parse_and_generate(args.csv, args.out)
    print(f"Successfully generated {args.out} with {count} city records.")


if __name__ == "__main__":
    main()
