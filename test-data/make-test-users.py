#!/usr/bin/env python3
"""Writes test-data/test-users.csv: 500 made-up people spread over the groups of every app in apps/.

Run it again after adding groups to an app. The result is the same every time (fixed seed).
These people are TEST DATA: load them with scripts/load-test-users.sh, which marks them as test
users, and remove them from the Users screen (Delete test users) before going live.
"""
import csv, os, random, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
random.seed(2027)

groups = []
for app in sorted(os.listdir(os.path.join(ROOT, 'apps'))):
    path = os.path.join(ROOT, 'apps', app, 'groups.yaml')
    if os.path.exists(path):
        for line in open(path):
            m = re.match(r'^([A-Z][A-Za-z0-9_]*):', line)
            if m and m.group(1) not in groups:
                groups.append(m.group(1))

FIRST = ('Aarav Aditi Akash Ananya Arjun Avni Dev Diya Farhan Gauri Harsh Ishaan Isha Jai Kabir Kavya Kiran Lakshmi Manav Meera Mihir Naina '
         'Neel Nisha Om Pari Pranav Priya Rahul Riya Rohan Saanvi Sahil Sana Shreya Tanvi Tara Uday Varun Vedika Vihaan Yash Zara Aisha Imran '
         'Omar Fatima Joseph Maria Daniel Sofia Liam Emma Noah Olivia Wei Mei Hiro Yuki Lars Ingrid Mateo Lucia Kwame Amara').split()
LAST = ('Sharma Iyer Rao Nair Menon Reddy Patel Shah Gupta Singh Khan Das Bose Joshi Kapoor Verma Pillai Malhotra Chatterjee Mehta Kulkarni '
        'Desai Banerjee Agarwal Thomas Fernandes DSouza Silva Chen Tanaka Sato Larsen Garcia Rossi Mensah Okafor Hughes Murphy').split()

# How many people each group gets: requesters and bankers are many, approvers are few.
def size(g):
    if g in ('Requesters', 'RelationshipManagers'):
        return 70
    if g.endswith('Admins') or g in ('CFOOffice', 'BoardCreditCommittee', 'InfoSecLeads', 'TreasuryApprovers', 'FraudLeads', 'Admins'):
        return 2
    if re.search(r'_(India|EMEA|Americas|APAC|North|South|East|West)$', g) or g.startswith('Category_') or g.startswith('Valuers_'):
        return 4
    return 5

seats = []
for g in groups:
    seats += [g] * size(g)
random.shuffle(seats)

people, used = [], set()
i = 0
while len(people) < 500:
    first, last = random.choice(FIRST), random.choice(LAST)
    base = f'{first}.{last}'.lower()
    uid, n = base, 1
    while uid in used:
        n += 1
        uid = f'{base}{n}'
    used.add(uid)
    mine = set()
    if seats:
        mine.add(seats.pop())
    # about one in eight people sit in a second group (people who cover two teams)
    if seats and random.random() < 0.125:
        mine.add(seats.pop())
    people.append({'id': uid, 'name': f'{first} {last}', 'email': f'{uid}@workflowgod.test', 'role': 'worker', 'groups': ';'.join(sorted(mine))})
    i += 1

# a few test admins who look after people and designs
for p in people[:3]:
    p['role'] = 'admin'

with open(os.path.join(ROOT, 'test-data', 'test-users.csv'), 'w', newline='') as f:
    w = csv.DictWriter(f, fieldnames=['id', 'name', 'email', 'role', 'groups'])
    w.writeheader()
    w.writerows(people)
covered = {g for p in people for g in p['groups'].split(';') if g}
print(f'{len(people)} people in {len(covered)} of {len(groups)} groups; {len(seats)} seats left over')
