# 인계 카드

## API

| 메서드 | 경로 | 인증 | 성공 |
| --- | --- | --- | --- |
| POST | `/api/v1/handover-cards` | Bearer | 201 |
| GET | `/api/v1/handover-cards/{code}` | 선택 | 200 |
| POST | `/api/v1/handover-cards/{code}/accept` | Bearer 및 필수 약관 | 201 |
| GET | `/api/v1/handover-cards?status=ACTIVE` | Bearer | 200 |
| DELETE | `/api/v1/handover-cards/{code}` | Bearer 및 카드 소유자 | 200 |

전체 OpenAPI 문서(`/v3/api-docs`)에서 인계 카드 API를 `Handover` 태그로 확인할 수 있다. 쿼리 `status`를 생략하면 보낸 카드 전체를 조회한다. 변형 응답, 오류 코드, 공통 응답 전체 JSON은 Swagger에서도 확인할 수 있다.

### 요청과 응답 예시

<details>
<summary>생성 요청</summary>

```json
{
  "clientRequestId": "550e8400-e29b-41d4-a716-446655440000",
  "petId": 12,
  "handoverDate": "2026-12-08",
  "share": {
    "routines": true,
    "recordDays": 14,
    "photoIds": [
      101
    ]
  },
  "shareSenderNickname": true,
  "consentAgreed": true
}
```

</details>

<details>
<summary>생성 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "code": "Xk7mPq2RtYzA",
      "url": "https://dev.pabom.app/h/Xk7mPq2RtYzA",
      "status": "ACTIVE",
      "expiresAt": "2026-12-15T18:00:00+09:00",
      "snapshotPreview": {
        "routinesCount": 1,
        "historyCount": 1,
        "hasPhoto": true,
        "photoCount": 1
      }
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards"
  }
}
```

</details>

<details>
<summary>비로그인 미리보기 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "code": "Xk7mPq2RtYzA",
      "status": "ACTIVE",
      "expiresAt": "2026-12-15T18:00:00+09:00",
      "handoverDate": "2026-12-08",
      "senderNickname": "유나",
      "pet": {
        "name": "모찌",
        "species": {
          "id": 1,
          "commonName": "크레스티드 게코"
        },
        "morph": "달마시안",
        "hatchedOn": "2026-04-10",
        "lifeStage": {
          "id": 2,
          "name": "준성체",
          "certainty": "CONFIRMED"
        },
        "sex": "UNKNOWN"
      },
      "photo": {
        "url": "https://example.com/signed-representative"
      },
      "routines": [
        {
          "itemName": "급여",
          "intervalDays": 1,
          "intervalText": "매일",
          "reviewLabel": null,
          "versionLabel": null
        }
      ],
      "recordDays": 14,
      "historyCount": 1,
      "history": [
        {
          "date": "2026-12-07",
          "occurredAt": "2026-12-07T20:00:00+09:00",
          "itemName": "급여",
          "outcome": "DONE",
          "feedingOutcome": null,
          "valueNum": null,
          "unit": null
        }
      ],
      "photos": [
        {
          "photoId": 101,
          "url": "https://example.com/signed-album"
        }
      ],
      "canAccept": false,
      "cannotAcceptReason": "LOGIN_REQUIRED"
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards/Xk7mPq2RtYzA"
  }
}
```

</details>

<details>
<summary>만료 카드 미리보기 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "code": "Xk7mPq2RtYzA",
      "status": "EXPIRED",
      "expiresAt": "2026-12-15T18:00:00+09:00",
      "canAccept": false,
      "cannotAcceptReason": "NOT_ACTIVE"
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards/Xk7mPq2RtYzA"
  }
}
```

</details>

<details>
<summary>수락 요청</summary>

```json
{
  "clientRequestId": "550e8400-e29b-41d4-a716-446655440001",
  "name": "모찌",
  "hatchedOn": "2026-04-10",
  "stageCertainty": "CONFIRMED",
  "lifeStageId": 2,
  "acquiredOn": "2026-12-08",
  "importRoutines": true
}
```

</details>

<details>
<summary>수락 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "pet": {
        "id": 40,
        "speciesId": 1,
        "name": "모찌",
        "morphs": [],
        "customMorph": "달마시안",
        "hatchedAt": "2026-04-10",
        "adoptedAt": "2026-12-08",
        "lifeStageId": 2,
        "stageCertainty": "CONFIRMED",
        "sex": "UNKNOWN",
        "sexCertainty": "UNKNOWN",
        "photoFileId": 303,
        "createdAt": "2026-12-08T10:00:00Z",
        "updatedAt": "2026-12-08T10:00:00Z",
        "registrationSource": "HANDOVER",
        "acquisitionType": "RECEIVED"
      },
      "routines": [
        {
          "routineId": 120,
          "id": 120,
          "petId": 40,
          "careItemCode": "FEED",
          "careItemName": "급여",
          "active": true,
          "intervalDays": 1,
          "cycleSource": "HANDOVER",
          "source": "HANDOVER",
          "defaultCycleDays": null,
          "minDays": null,
          "maxDays": null,
          "isOutOfRange": null,
          "nextDueAt": "2026-12-08T12:00:00+09:00",
          "startDate": "2026-12-08",
          "guidelineVersion": null,
          "recordType": null,
          "foodName": null,
          "description": null
        }
      ],
      "routinesImported": true
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards/Xk7mPq2RtYzA/accept"
  }
}
```

</details>

<details>
<summary>보낸 목록 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "items": [
        {
          "code": "Xk7mPq2RtYzA",
          "url": "https://dev.pabom.app/h/Xk7mPq2RtYzA",
          "pet": {
            "id": 12,
            "name": "모찌",
            "photoUrl": "https://example.com/signed-representative"
          },
          "status": "ACTIVE",
          "handoverDate": "2026-12-08",
          "share": {
            "routines": true,
            "recordDays": 14,
            "photoCount": 1
          },
          "shareSenderNickname": true,
          "createdAt": "2026-12-08T18:00:00+09:00",
          "expiresAt": "2026-12-15T18:00:00+09:00",
          "viewCount": 3,
          "acceptedAt": null,
          "revokedAt": null
        }
      ]
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards"
  }
}
```

</details>

<details>
<summary>취소 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "code": "Xk7mPq2RtYzA",
      "status": "REVOKED",
      "revokedAt": "2026-12-08T19:00:00+09:00"
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards/Xk7mPq2RtYzA"
  }
}
```

</details>

미리보기, 보낸 목록, 취소에는 요청 본문이 없다.

### 기록 미공유와 활성 루틴 예시

아래 생성 성공 JSON은 같은 공유 루틴·사진 조건에서 `recordDays=0`으로 발급한 경우와 `recordDays=14`로 발급했지만 기간 내 기록이 없는 경우에 모두 적용된다. 생성 응답에는 `recordDays` 필드가 없으며 미리보기와 보낸 목록에서 선택값을 확인할 수 있다. 위의 비로그인 미리보기 응답은 급여 루틴만 활성이고 다른 루틴이 비활성인 카드에도 적용된다.

<details>
<summary>기록 미공유 생성 요청</summary>

```json
{
  "clientRequestId": "550e8400-e29b-41d4-a716-446655440000",
  "petId": 12,
  "handoverDate": "2026-12-08",
  "share": {
    "routines": true,
    "recordDays": 0,
    "photoIds": []
  },
  "shareSenderNickname": false,
  "consentAgreed": true
}
```

</details>

<details>
<summary>기록 미공유 및 14일 공유 기간 내 기록 0건 생성 성공 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "code": "Xk7mPq2RtYzA",
      "url": "https://dev.pabom.app/h/Xk7mPq2RtYzA",
      "status": "ACTIVE",
      "expiresAt": "2026-12-15T18:00:00+09:00",
      "snapshotPreview": {
        "routinesCount": 0,
        "historyCount": 0,
        "hasPhoto": false,
        "photoCount": 0
      }
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards"
  }
}
```

</details>

<details>
<summary>기록 미공유 미리보기 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "code": "Xk7mPq2RtYzA",
      "status": "ACTIVE",
      "expiresAt": "2026-12-15T18:00:00+09:00",
      "handoverDate": "2026-12-08",
      "senderNickname": null,
      "pet": {
        "name": "모찌",
        "species": {
          "id": 1,
          "commonName": "크레스티드 게코"
        },
        "morph": "달마시안",
        "hatchedOn": "2026-04-10",
        "lifeStage": {
          "id": 2,
          "name": "준성체",
          "certainty": "CONFIRMED"
        },
        "sex": "UNKNOWN"
      },
      "photo": null,
      "routines": [
        {
          "itemName": "급여",
          "intervalDays": 1,
          "intervalText": "매일",
          "reviewLabel": null,
          "versionLabel": null
        }
      ],
      "recordDays": 0,
      "historyCount": 0,
      "history": [],
      "photos": [],
      "canAccept": false,
      "cannotAcceptReason": "LOGIN_REQUIRED"
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards/Xk7mPq2RtYzA"
  }
}
```

</details>

<details>
<summary>14일 공유 기간 내 기록 0건 미리보기 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "code": "Xk7mPq2RtYzA",
      "status": "ACTIVE",
      "expiresAt": "2026-12-15T18:00:00+09:00",
      "handoverDate": "2026-12-08",
      "senderNickname": null,
      "pet": {
        "name": "모찌",
        "species": {
          "id": 1,
          "commonName": "크레스티드 게코"
        },
        "morph": "달마시안",
        "hatchedOn": "2026-04-10",
        "lifeStage": {
          "id": 2,
          "name": "준성체",
          "certainty": "CONFIRMED"
        },
        "sex": "UNKNOWN"
      },
      "photo": null,
      "routines": [
        {
          "itemName": "급여",
          "intervalDays": 1,
          "intervalText": "매일",
          "reviewLabel": null,
          "versionLabel": null
        }
      ],
      "recordDays": 14,
      "historyCount": 0,
      "history": [],
      "photos": [],
      "canAccept": false,
      "cannotAcceptReason": "LOGIN_REQUIRED"
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards/Xk7mPq2RtYzA"
  }
}
```

</details>

<details>
<summary>활성 루틴 0개 미리보기 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "code": "Xk7mPq2RtYzA",
      "status": "ACTIVE",
      "expiresAt": "2026-12-15T18:00:00+09:00",
      "handoverDate": "2026-12-08",
      "senderNickname": null,
      "pet": {
        "name": "모찌",
        "species": {
          "id": 1,
          "commonName": "크레스티드 게코"
        },
        "morph": "달마시안",
        "hatchedOn": "2026-04-10",
        "lifeStage": {
          "id": 2,
          "name": "준성체",
          "certainty": "CONFIRMED"
        },
        "sex": "UNKNOWN"
      },
      "photo": null,
      "routines": [],
      "recordDays": 0,
      "historyCount": 0,
      "history": [],
      "photos": [],
      "canAccept": false,
      "cannotAcceptReason": "LOGIN_REQUIRED"
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards/Xk7mPq2RtYzA"
  }
}
```

</details>

<details>
<summary>체크리스트 미공유 미리보기 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "code": "Xk7mPq2RtYzA",
      "status": "ACTIVE",
      "expiresAt": "2026-12-15T18:00:00+09:00",
      "handoverDate": "2026-12-08",
      "senderNickname": null,
      "pet": {
        "name": "모찌",
        "species": {
          "id": 1,
          "commonName": "크레스티드 게코"
        },
        "morph": "달마시안",
        "hatchedOn": "2026-04-10",
        "lifeStage": {
          "id": 2,
          "name": "준성체",
          "certainty": "CONFIRMED"
        },
        "sex": "UNKNOWN"
      },
      "photo": null,
      "routines": null,
      "recordDays": 0,
      "historyCount": 0,
      "history": [],
      "photos": [],
      "canAccept": false,
      "cannotAcceptReason": "LOGIN_REQUIRED"
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards/Xk7mPq2RtYzA"
  }
}
```

</details>

<details>
<summary>기록 미공유 보낸 목록 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "items": [
        {
          "code": "Xk7mPq2RtYzA",
          "url": "https://dev.pabom.app/h/Xk7mPq2RtYzA",
          "pet": {
            "id": 12,
            "name": "모찌",
            "photoUrl": null
          },
          "status": "ACTIVE",
          "handoverDate": "2026-12-08",
          "share": {
            "routines": true,
            "recordDays": 0,
            "photoCount": 0
          },
          "shareSenderNickname": false,
          "createdAt": "2026-12-08T18:00:00+09:00",
          "expiresAt": "2026-12-15T18:00:00+09:00",
          "viewCount": 3,
          "acceptedAt": null,
          "revokedAt": null
        }
      ]
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T09:00:00",
    "path": "/api/v1/handover-cards"
  }
}
```

</details>

<details>
<summary>기록·사진 0건 및 빈 체크리스트 카드 수락 요청</summary>

```json
{
  "clientRequestId": "550e8400-e29b-41d4-a716-446655440001",
  "name": "모찌",
  "hatchedOn": "2026-04-10",
  "stageCertainty": "CONFIRMED",
  "lifeStageId": 2,
  "acquiredOn": "2026-12-08",
  "importRoutines": true
}
```

</details>

<details>
<summary>기록·사진 0건 및 빈 체크리스트 카드 수락 응답</summary>

```json
{
  "resultType": "SUCCESS",
  "success": {
    "data": {
      "pet": {
        "id": 40,
        "speciesId": 1,
        "name": "모찌",
        "morphs": [],
        "customMorph": "달마시안",
        "hatchedAt": "2026-04-10",
        "adoptedAt": "2026-12-08",
        "lifeStageId": 2,
        "stageCertainty": "CONFIRMED",
        "sex": "UNKNOWN",
        "sexCertainty": "UNKNOWN",
        "photoFileId": null,
        "createdAt": "2026-12-08T10:00:00Z",
        "updatedAt": "2026-12-08T10:00:00Z",
        "registrationSource": "HANDOVER",
        "acquisitionType": "RECEIVED"
      },
      "routines": [],
      "routinesImported": true
    }
  },
  "error": null,
  "meta": {
    "timestamp": "2026-12-08T10:00:00",
    "path": "/api/v1/handover-cards/Xk7mPq2RtYzA/accept"
  }
}
```

</details>

## 생성과 확인

- UUID `clientRequestId`, 소유한 활성 개체의 `petId`, `consentAgreed: true`는 필수다. 동의 누락 또는 거부는 400 `VALIDATION_FAILED`다. 같은 사용자가 동일한 UUID 및 동일 요청을 재전송하면 기존 카드로 응답한다. 같은 UUID의 요청 본문을 바꾸면 400이다.
- 새 카드의 `handoverDate`를 생략하거나 null로 보내면 KST 오늘을 사용한다. 오늘과 미래 날짜를 허용하며 미래 날짜의 상한은 없다. KST 기준 과거 날짜는 400 `VALIDATION_FAILED`다.
- 공유 기본값은 체크리스트 켜짐, 14일 기록, 사진첩 선택 없음, 닉네임 비공개다. 사진첩은 해당 개체의 삭제되지 않은 소유 사진 ID를 중복 없이 최대 10장 선택한다. 대표 사진은 별도로 포함한다.
- `share.recordDays`는 0(최근 기록 넘기지 않음), 14(최근 2주), 28(최근 4주)을 허용한다. 생략 또는 null이면 14다. 다른 값이나 타입은 400 `VALIDATION_FAILED`다. 14일과 28일은 KST 오늘을 포함하며, 원본 발생 시각과 기록 유형을 유지한다. 삭제된 기록과 정정 이력은 제외한다.
- 기간 내 기록이 0건이거나 기록을 공유하지 않아도 카드를 생성하고 수락할 수 있다. 이때 생성 응답과 미리보기의 `historyCount`는 0, 미리보기의 `history`는 빈 배열이다. 미리보기와 보낸 목록에는 선택한 `recordDays`가 표시된다. 기록과 사진이 모두 없는 카드도 허용하며 사진 공유는 기존 선택 정책을 따른다.
- 공개 미리보기의 `routines`에는 활성 루틴만 기존 순서로 표시한다. 체크리스트 미공유 시 null, 공유했지만 활성 루틴이 없으면 빈 배열이다. 생성 응답의 `routinesCount`도 활성 루틴 수다. 기존 카드의 스냅샷이 남아 있으면 동일한 기준으로 재요청 응답을 집계한다. 종료되어 스냅샷이 정리된 기존 카드의 재요청 응답은 저장된 집계값을 반환한다. 수락용 스냅샷은 비활성 루틴도 보관한다.
- 공유 범위를 등록 전에 확인하려면 `GET /api/v1/records?petId=…&from=…&to=…`를 마지막 커서까지 조회해 기록 수를 계산한다. `GET /api/v1/pets/{petId}/routines`로 관리 항목을 조회한다. 대표 사진은 개체 상세, 사진 선택과 개수는 기존 사진첩 API와 화면 선택 상태에서 확인한다. 최종 검증과 집계 기준은 카드 생성 결과의 `snapshotPreview`다.
- 카드의 유효기간은 발급 시각부터 7일이다. 12자리 코드는 대소문자를 구분한다. 같은 개체의 이전 활성 카드는 새 카드·스냅샷·파일 참조 저장과 같은 트랜잭션에서 취소된다. 새 생성이 실패하면 이전 카드를 유지한다.

`recordDays=0` 저장에는 `V20261208000200` 적용이 필요하다. 마이그레이션은 허용값 제약만 확장한다. 이전 허용값으로 제약을 되돌리려면 먼저 0일 카드의 처리 방침을 정해야 한다.

## 공개 조회와 수락

- 활성 카드만 스냅샷을 제공한다. 닉네임을 공개한 카드에는 조회 시점 닉네임을 표시한다. 로그인 상태와 카드 소유 여부에 따라 `LOGIN_REQUIRED`, `SELF` 또는 `null`을 반환한다. 종료 카드는 공통 메타 및 카드 상태·만료 시각만 제공하며 `cannotAcceptReason`은 `NOT_ACTIVE`다.
- 공개 조회에는 `Cache-Control: no-store`, `X-Robots-Tag: noindex`를 설정한다. 인스턴스당 기본 조회 제한은 접속 IP별 분당 60회, 전체 분당 3,000회다. 유효한 카드 상세를 반환할 때 조회 횟수와 마지막 조회 시각을 저장한다.
- 프론트엔드는 `/h/{code}`와 `expiresAt`을 사용한다. 로그인·약관 동의를 시작하기 전에 동일 출처의 경로를 저장하고, 인증 완료 후 그 코드로 돌아온다. 기존 콜백과 리디렉션 허용 목록을 그대로 사용한다. OG 미리보기는 정적 제목·이미지를 사용해 메신저 캐시에 닉네임이나 스냅샷이 남지 않도록 한다. QR, 이미지 저장, 공유창, 딥링크 전환은 프론트엔드가 담당한다.
- 기존 성장 단계 확실성 값은 `CONFIRMED`, `ESTIMATED`, `UNKNOWN`이다. 수락 요청의 `hatchedOn`과 `acquiredOn`은 기존 개체 응답의 `hatchedAt`, `adoptedAt`으로 반환한다. 누락 값은 인계 스냅샷과 인계일에서 채우며 `UNKNOWN`의 단계는 비워 둘 수 있다. 원본 모프와 종 ID는 수신자가 바꾸지 않는다. 현재 종 카탈로그의 `id`와 `commonName`을 제공한다. 공식명·학명·화이트리스트 번호는 원천 필드가 추가될 때 확장한다.
- 수락은 카드당 한 번만 가능하며 소유자 자신은 수락할 수 없다. 동일한 수신자·UUID·요청은 저장된 수락 결과를 재전송한다. 종료 카드의 새 수락은 409다. 기존 개체 등록과 루틴 응답 필드에 각각 `registrationSource`, `acquisitionType`과 `id`, `source`를 추가해 반환한다.
- 공유 체크리스트를 가져오면 스냅샷의 주기와 활성 여부를 적용한다. KST 수락일을 기준으로 기존 관리 항목의 첫 예정일 규칙을 사용하고, 별도 규칙이 없는 활성 항목은 수락일 정오에 시작한다. 비활성 항목에는 예정일이 없다. 가져오지 않으면 기존 가이드라인 기반 등록 흐름을 사용한다. 빈 공유 목록에서 가져오기 선택을 생략하면 가이드라인을 적용한다. 포기·완료·미루기 상태를 복제하지 않으며, 복제 기록을 새 루틴 ID와 분리해 새 일정에 완료로 집계하지 않는다.
- 수락한 개체·기록·사진·루틴은 수신자 소유다. 기존 기록 목록과 상세에서 `source: HANDOVER`인 기록을 조회할 수 있다. 원본과 수신본 사이에 양도·양수 신고나 관련 할 일이 생성되지 않는다. 이벤트 활성 목록은 기존 정책을 유지한다.

## 삭제와 보관

- 원본 개체 삭제는 미수락 카드를 같은 트랜잭션에서 취소한다. 이미 만료한 카드는 만료 상태를 유지한다. 삭제가 롤백되면 카드도 원래 상태로 돌아간다. 종료 카드는 재활성화하지 않는다.
- 발송자가 탈퇴하면 보낸 카드와 스냅샷·공유 사진 참조를 즉시 정리한다. 과거 수락 결과는 수신자 소유로 남는다. 수신자가 탈퇴하면 수락 결과와 수신 데이터가 기존 탈퇴 정리 작업을 따른다. 개체 삭제와 탈퇴는 사용자 행에서, 수락은 양쪽 사용자 행을 ID 오름차순으로 잠근 뒤 카드 행에서 직렬화한다.
- 요청 시각이 만료 시각 이상이면 바로 접근을 차단한다. 스케줄러가 종료 상태와 참조를 정리하며 수락·취소·삭제도 참조를 즉시 해제한다. 보낸 목록에는 이력용 이름과 공유 범위가 남는다. 종료 목록 썸네일은 소유자가 현재 접근 가능한 대표 사진을 사용하며 종료 카드의 공개 미리보기에는 사진이 없다.
- 파일별로 수신자 소유의 새 파일 ID를 발급한다. S3 객체는 공유하며 카드와 파일 메타데이터의 유효한 참조가 사라진 뒤 기존 삭제 작업이 S3 객체를 지운다. S3에 객체를 복제하지 않으므로 수락 DB 롤백 시 S3 보상 요청이 필요 없다. 공유 잠금과 기존 삭제 재시도를 사용한다. 미리보기의 URL 유효기간은 최대 10분 및 카드 남은 기간 중 짧은 값이다. 미리 발급된 URL은 기존 S3 정책상 취소 이후에도 해당 URL의 만료까지 유효할 수 있다.
- 환경별 기본 URL은 로컬 `http://localhost:3000`, 개발 `https://dev.pabom.app`, 운영 `https://pabom.app`이다. `HANDOVER_FRONTEND_URL`은 기본과 다를 때만 설정한다. 애플리케이션 오류 로그에는 카드 코드를 남기지 않는다. 배포 프록시와 FE의 `/h/{code}` 라우트에도 전체 경로 및 코드 로깅을 피하도록 로그 설정을 적용한다. 프록시는 외부의 `Forwarded`를 제거하고 검증된 접속 IP로 `X-Forwarded-For`를 덮어쓴다.

사진첩의 인계 항목, 정렬·커서 및 한도는 [사진첩 정책](photo-album-policy.md)을 따른다.

## 변경 파일

<details>
<summary>파일 목록</summary>

- `docs/photo-album-policy.md`
- `src/main/java/com/pabom/backend/careguideline/application/service/RoutineDueDateCalculator.java`
- `src/main/java/com/pabom/backend/file/application/service/FileCleanupService.java`
- `src/main/java/com/pabom/backend/file/application/service/FileUploadService.java`
- `src/main/java/com/pabom/backend/file/domain/entity/File.java`
- `src/main/java/com/pabom/backend/file/domain/type/FilePurpose.java`
- `src/main/java/com/pabom/backend/file/infrastructure/persistence/FileJpaRepository.java`
- `src/main/java/com/pabom/backend/file/presentation/FileController.java`
- `src/main/java/com/pabom/backend/file/presentation/docs/FileControllerDocs.java`
- `src/main/java/com/pabom/backend/global/error/GlobalExceptionHandler.java`
- `src/main/java/com/pabom/backend/pet/application/service/PetCleanupService.java`
- `src/main/java/com/pabom/backend/pet/application/service/PetCommandService.java`
- `src/main/java/com/pabom/backend/pet/application/service/PetValidator.java`
- `src/main/java/com/pabom/backend/pet/domain/entity/Pet.java`
- `src/main/java/com/pabom/backend/record/application/service/RecordService.java`
- `src/main/java/com/pabom/backend/record/domain/entity/CareRecord.java`
- `src/main/java/com/pabom/backend/record/domain/entity/Routine.java`
- `src/main/java/com/pabom/backend/record/domain/type/CycleSource.java`
- `src/main/java/com/pabom/backend/record/domain/type/RecordSource.java`
- `src/main/java/com/pabom/backend/record/infrastructure/persistence/CareRecordJpaRepository.java`
- `src/main/java/com/pabom/backend/record/presentation/docs/PetPhotosControllerDocs.java`
- `src/main/java/com/pabom/backend/record/presentation/response/PetPhotosResponse.java`
- `src/main/java/com/pabom/backend/user/application/service/WithdrawalCleanupService.java`
- `src/main/java/com/pabom/backend/user/application/service/WithdrawalService.java`
- `src/main/resources/application-dev.yml`
- `src/main/resources/application-prod.yml`
- `src/main/resources/application.yml`
- `src/test/java/com/pabom/backend/file/application/service/FileCleanupIntegrationTest.java`
- `src/test/java/com/pabom/backend/file/presentation/FileControllerTest.java`
- `src/test/java/com/pabom/backend/migration/DatabaseMigrationTest.java`
- `docs/handover-card-policy.md`
- `src/main/java/com/pabom/backend/file/application/service/SharedPhotoService.java`
- `src/main/java/com/pabom/backend/file/domain/entity/SharedPhotoObject.java`
- `src/main/java/com/pabom/backend/file/infrastructure/persistence/SharedPhotoObjectRepository.java`
- `src/main/java/com/pabom/backend/global/web/StrictBooleanDeserializer.java`
- `src/main/java/com/pabom/backend/handover/application/HandoverLifecycle.java`
- `src/main/java/com/pabom/backend/handover/application/HandoverService.java`
- `src/main/java/com/pabom/backend/handover/application/HandoverSnapshot.java`
- `src/main/java/com/pabom/backend/handover/application/HandoverSnapshots.java`
- `src/main/java/com/pabom/backend/handover/domain/HandoverCard.java`
- `src/main/java/com/pabom/backend/handover/domain/HandoverError.java`
- `src/main/java/com/pabom/backend/handover/domain/HandoverPhotoReference.java`
- `src/main/java/com/pabom/backend/handover/domain/HandoverReceipt.java`
- `src/main/java/com/pabom/backend/handover/domain/HandoverStatus.java`
- `src/main/java/com/pabom/backend/handover/infrastructure/HandoverCardRepository.java`
- `src/main/java/com/pabom/backend/handover/infrastructure/HandoverPhotoReferenceRepository.java`
- `src/main/java/com/pabom/backend/handover/infrastructure/HandoverReceiptRepository.java`
- `src/main/java/com/pabom/backend/handover/presentation/HandoverController.java`
- `src/main/java/com/pabom/backend/handover/presentation/HandoverDtos.java`
- `src/main/java/com/pabom/backend/handover/presentation/HandoverOpenApi.java`
- `src/main/java/com/pabom/backend/handover/presentation/HandoverRateLimiter.java`
- `src/main/resources/db/migration/V20261208000100__create_handover_cards.sql`
- `src/test/java/com/pabom/backend/handover/domain/HandoverCardTest.java`
- `src/test/java/com/pabom/backend/handover/presentation/HandoverIntegrationTest.java`

</details>
