# S3 이미지 생명주기

| 파일 상태 또는 참조 | 처리 시점 |
| --- | --- |
| 개체·기록에 등록된 적 없는 이미지 | 기존 TEMP 만료 시각인 업로드 후 24시간에 검사한다. |
| 개체 사진 변경·제거 | 이전 파일을 같은 트랜잭션에서 삭제 후보로 등록한다. 다른 개체나 기록이 계속 참조하면 보존한다. |
| 기록 사진 변경·제거 | 이전 파일을 후보에 등록한다. 다른 활성 연결이나 복구 가능 기록이 참조하면 보존한다. |
| 개체 Soft Delete | 기존 30일 동안 개체 사진과 연결된 기록 사진을 보호한다. 물리 정리에서 개체·기록·정정 이력을 제거하고 같은 트랜잭션에서 해당 파일을 후보로 등록한다. |
| 기록 Soft Delete | 서버 삭제 시각부터 5초 동안 현재 사진을 보존한다. 이후 다른 유효한 참조가 없으면 만료된 FK를 해제하고 파일을 정리한다. |
| 회원 탈퇴 | 기존 24시간 이내 삭제 정책이 우선한다. 복구 기간이나 TEMP 유예를 기다리지 않고 사용자 데이터를 정리하고 같은 트랜잭션에서 소유 파일을 등록한다. 소유 파일까지 삭제된 후 탈퇴 정리 작업을 완료한다. |

기존 기록 정정 이력의 보존 기간과 스냅샷은 그대로 유지한다. 이전 마이그레이션이 백필한 사진 ID는 이력 조회에 남기며 물리 파일은 현재 연결이나 복구 가능 기간에 따라 보존한다. 현재 업로드를 지원하는 용도는 `PET_PHOTO`, `RECORD_PHOTO`이며, 새 파일 참조 도메인을 추가할 때는 정리 쿼리와 참조 등록 잠금도 함께 추가한다. 첨부 정책은 [사진첩과 사진 사용량 정책](photo-album-policy.md)을 참고한다.

## 삭제와 재시도

1. 참조 변경 또는 도메인 정리와 함께 `files.cleanup_retry_at`에 후보를 기록한다. 예약 이력이 없는 기존 파일도 TEMP 만료가 지난 뒤 후보가 된다.
2. 커밋 후 처리기가 사용자 행과 파일 행 순서로 잠금을 잡고 현재 참조, 개체 보존 기간, 복구 가능 기록을 다시 확인한다. 이미 복구 기한이 지난 기록의 FK만 해제하고 기존 `DELETED` 상태와 삭제 작업을 커밋한다. 개체·기록에서 새 사진을 연결할 때도 같은 행을 잠그고 `DELETED`를 거절한다.
3. 별도 트랜잭션에서 파일 행을 잠그고 참조를 한 번 더 확인한 뒤 `S3FileStorageAdapter`로 삭제한다. 같은 파일을 다른 인스턴스가 처리하면 행 잠금 뒤 다시 상태를 확인한다. S3 성공 후 DB 삭제가 실패해도 커밋된 삭제 상태에서 같은 키로 재시도한다.
4. 실패 시 파일 ID와 예외 유형을 기록하고 다음 실행 시각을 갱신한다. 재시도 시각 저장까지 실패해도 이전 삭제 작업이 DB에 남는다. 탈퇴 작업은 기존 재시도 정책으로 다시 실행하며, 소유 파일이 남아 있으면 완료 상태로 전환하지 않는다.

스케줄러 기본값은 `app.files.cleanup-interval-ms=300000`(초기 지연과 실행 간격), `app.files.cleanup-batch-size=50`, `app.files.cleanup-retry-delay-ms=300000`이다. 환경변수로는 각각 `APP_FILES_CLEANUP_INTERVAL_MS`, `APP_FILES_CLEANUP_BATCH_SIZE`, `APP_FILES_CLEANUP_RETRY_DELAY_MS`를 사용한다. 개체·탈퇴 스케줄러의 기존 설정은 그대로 적용한다. 파일 삭제 요청의 AWS SDK 전체 제한은 15초다. 업로드 트랜잭션 실패 직후의 기존 S3 보상 삭제도 유지한다. DB에 한 번도 기록되지 않은 업로드 키는 DB 스케줄러가 발견할 수 없으므로, 보상 삭제 자체의 실패는 이 정리 대상에서 벗어난다.

## S3 권한 및 Versioning

개발·운영 애플리케이션의 EC2 인스턴스 역할, 버킷 정책, 권한 경계를 확인해 실제 이미지 객체 범위에 `s3:DeleteObject`가 허용되는지 확인한다. GitHub 배포 역할과 애플리케이션 역할은 별도로 확인한다. AWS 콘솔의 S3 **Properties → Bucket Versioning** 또는 읽기 권한이 있는 계정의 `aws s3api get-bucket-versioning --bucket <bucket>`으로 개발·운영 버킷 상태를 확인한다. [S3 DeleteObject 권한](https://docs.aws.amazon.com/AmazonS3/latest/API/API_DeleteObject.html) · [GetBucketVersioning](https://docs.aws.amazon.com/AmazonS3/latest/API/API_GetBucketVersioning.html)

Versioning이 켜져 있으면 버전 ID 없는 삭제가 Delete Marker를 만들고 이전 데이터 버전은 남을 수 있다. 탈퇴 작업 완료는 현재 키 삭제 성공을 기준으로 하므로 Versioning이 활성화되거나 과거에 활성화된 버킷에서 이전 버전까지 24시간 내 영구 삭제하려면 별도의 승인된 버전 삭제 정책이 필요하다. 버전 삭제는 `s3:DeleteObjectVersion` 권한과 대상 버전 확인이 필요하므로 배포 전 버킷 상태 및 개인정보 정책과 함께 확인한다. 참조 중인 이미지도 만료시킬 수 있는 전체 prefix Lifecycle Rule은 적용하지 않는다. [S3 버전 삭제 동작](https://docs.aws.amazon.com/AmazonS3/latest/userguide/DeletingObjectVersions.html)
