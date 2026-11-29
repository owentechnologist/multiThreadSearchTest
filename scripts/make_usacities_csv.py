#!/usr/bin/env python3
"""
Builds src/main/resources/usacitiesNoQuotes.csv from USCities.json
(https://github.com/millbj92/US-Zip-Codes-JSON - MIT License, Copyright (c) 2022 Brandon Miller)

usage: python3 scripts/make_usacities_csv.py USCities.json src/main/resources/usacitiesNoQuotes.csv

USCities.json has one record per zip code; the csv has one row per city + state, in the same
column layout as canadacitiesNoQuotes.csv so CityDataLoader can load either file:
  - lat/lng is the average of the city's zip code coordinates
  - postal is the space separated list of the city's zip codes (zero padded to 5 digits)
  - id is 'US' + the city's lowest zip code (keeps city_<id> keys clear of the canadian ids)
  - population, density, timezone and ranking are not in the source data and are left empty
  - cities with no coordinates at all are dropped (geopoint is required by the index)
  - cities already in canadacitiesNoQuotes.csv (New York and Brooklyn) are dropped
"""
import collections
import json
import sys

STATE_NAMES = {
    "AL": "Alabama", "AK": "Alaska", "AZ": "Arizona", "AR": "Arkansas", "CA": "California",
    "CO": "Colorado", "CT": "Connecticut", "DE": "Delaware", "DC": "District of Columbia",
    "FL": "Florida", "GA": "Georgia", "HI": "Hawaii", "ID": "Idaho", "IL": "Illinois",
    "IN": "Indiana", "IA": "Iowa", "KS": "Kansas", "KY": "Kentucky", "LA": "Louisiana",
    "ME": "Maine", "MD": "Maryland", "MA": "Massachusetts", "MI": "Michigan", "MN": "Minnesota",
    "MS": "Mississippi", "MO": "Missouri", "MT": "Montana", "NE": "Nebraska", "NV": "Nevada",
    "NH": "New Hampshire", "NJ": "New Jersey", "NM": "New Mexico", "NY": "New York",
    "NC": "North Carolina", "ND": "North Dakota", "OH": "Ohio", "OK": "Oklahoma", "OR": "Oregon",
    "PA": "Pennsylvania", "RI": "Rhode Island", "SC": "South Carolina", "SD": "South Dakota",
    "TN": "Tennessee", "TX": "Texas", "UT": "Utah", "VT": "Vermont", "VA": "Virginia",
    "WA": "Washington", "WV": "West Virginia", "WI": "Wisconsin", "WY": "Wyoming",
    "AS": "American Samoa", "FM": "Federated States of Micronesia", "GU": "Guam",
    "MH": "Marshall Islands", "MP": "Northern Mariana Islands", "PR": "Puerto Rico",
    "PW": "Palau", "VI": "U.S. Virgin Islands",
    "AA": "Armed Forces Americas", "AE": "Armed Forces Europe", "AP": "Armed Forces Pacific",
}
ALREADY_IN_CANADA_FILE = {("New York", "NY"), ("Brooklyn", "NY")}
HEADER = "city,city_ascii,province_id,province_name,lat,lng,population,density,timezone,ranking,postal,id"


def main(json_path, csv_path):
    records = json.load(open(json_path))
    cities = collections.defaultdict(list)
    for r in records:
        cities[(r["city"], r["state"])].append(r)

    rows, dropped_no_coords = [], []
    for (city, state), recs in cities.items():
        if (city, state) in ALREADY_IN_CANADA_FILE:
            continue
        located = [r for r in recs if r["latitude"] != "" and r["longitude"] != ""]
        if not located:
            dropped_no_coords.append((city, state))
            continue
        for field in (city, state):
            assert "," not in field and '"' not in field, field
        zips = sorted(r["zip_code"] for r in recs)
        lat = sum(r["latitude"] for r in located) / len(located)
        lng = sum(r["longitude"] for r in located) / len(located)
        rows.append((zips[0], ",".join([
            city, city, state, STATE_NAMES[state], f"{lat:.4f}", f"{lng:.4f}", "", "", "", "",
            " ".join(f"{z:05d}" for z in zips), f"US{zips[0]:05d}",
        ])))

    rows.sort()
    with open(csv_path, "w", newline="") as out:
        out.write(HEADER + "\r\n")  # same line endings as canadacitiesNoQuotes.csv
        for _, row in rows:
            out.write(row + "\r\n")
    print(f"{len(records)} zip codes -> {len(rows)} cities written to {csv_path}")
    print(f"dropped (no coordinates): {dropped_no_coords}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
