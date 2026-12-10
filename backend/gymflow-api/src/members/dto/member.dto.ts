import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform, Type } from 'class-transformer';
import {
  IsBoolean,
  IsEmail,
  IsEnum,
  IsIn,
  IsInt,
  IsOptional,
  IsString,
  IsUrl,
  IsUUID,
  Length,
  Matches,
  Max,
  MaxLength,
  Min,
  ValidateIf,
} from 'class-validator';
import { Gender, MemberStatus } from '../../generated/prisma/enums.js';

const DATE_ONLY = /^\d{4}-\d{2}-\d{2}$/;

/** Trims strings; blank optional strings become null ("not provided" / "clear"). */
const trimToNull = () =>
  Transform(({ value }: { value: unknown }) => {
    if (typeof value !== 'string') return value;
    const t = value.trim();
    return t.length === 0 ? null : t;
  });

const trim = () =>
  Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() : value,
  );

const lowerTrimToNull = () =>
  Transform(({ value }: { value: unknown }) => {
    if (typeof value !== 'string') return value;
    const t = value.trim().toLowerCase();
    return t.length === 0 ? null : t;
  });

/** Required on create; on update it may be omitted but never set to null. */
const presentUnlessUndefined = () =>
  ValidateIf((_: unknown, v: unknown) => v !== undefined);

class MemberProfileFields {
  @ApiPropertyOptional({ example: 'ali@example.com' })
  @IsOptional()
  @lowerTrimToNull()
  @IsEmail()
  @MaxLength(254)
  email?: string | null;

  @ApiPropertyOptional({ enum: Gender })
  @IsOptional()
  @IsEnum(Gender)
  gender?: Gender | null;

  @ApiPropertyOptional({ example: '1995-04-21', description: 'YYYY-MM-DD' })
  @IsOptional()
  @trimToNull()
  @Matches(DATE_ONLY, { message: 'dateOfBirth must be YYYY-MM-DD' })
  dateOfBirth?: string | null;

  @ApiPropertyOptional({
    description: 'HTTPS URL of an already-uploaded image',
  })
  @IsOptional()
  @trimToNull()
  @IsUrl({ protocols: ['https'], require_protocol: true })
  @MaxLength(500)
  profileImageUrl?: string | null;

  @ApiPropertyOptional()
  @IsOptional()
  @trimToNull()
  @IsString()
  @MaxLength(300)
  addressLine?: string | null;

  @ApiPropertyOptional()
  @IsOptional()
  @trimToNull()
  @IsString()
  @MaxLength(100)
  city?: string | null;

  @ApiPropertyOptional()
  @IsOptional()
  @trimToNull()
  @IsString()
  @MaxLength(120)
  emergencyContactName?: string | null;

  @ApiPropertyOptional({ example: '03211234567' })
  @IsOptional()
  @trimToNull()
  @IsString()
  @MaxLength(32)
  emergencyContactPhone?: string | null;

  @ApiPropertyOptional({ example: 'Brother' })
  @IsOptional()
  @trimToNull()
  @IsString()
  @MaxLength(60)
  emergencyContactRelation?: string | null;

  @ApiPropertyOptional()
  @IsOptional()
  @trimToNull()
  @IsString()
  @MaxLength(2000)
  notes?: string | null;

  @ApiPropertyOptional({
    description:
      'Register anyway when a member with the same phone or email already exists.',
  })
  @IsOptional()
  @IsBoolean()
  confirmDuplicate?: boolean;
}

export class CreateMemberDto extends MemberProfileFields {
  @ApiProperty({ example: 'Ali' })
  @trim()
  @IsString()
  @Length(1, 80)
  firstName!: string;

  @ApiProperty({ example: 'Khan' })
  @trim()
  @IsString()
  @Length(1, 80)
  lastName!: string;

  @ApiProperty({
    example: '0300 1234567',
    description:
      "Local or international; stored as E.164 using the gym's country.",
  })
  @trim()
  @IsString()
  @Length(5, 32)
  phone!: string;

  @ApiPropertyOptional({
    description:
      'Home branch. Optional when the caller can access exactly one branch.',
  })
  @IsOptional()
  @IsUUID()
  branchId?: string;
}

export class UpdateMemberDto extends MemberProfileFields {
  @ApiPropertyOptional()
  @presentUnlessUndefined()
  @trim()
  @IsString()
  @Length(1, 80)
  firstName?: string;

  @ApiPropertyOptional()
  @presentUnlessUndefined()
  @trim()
  @IsString()
  @Length(1, 80)
  lastName?: string;

  @ApiPropertyOptional()
  @presentUnlessUndefined()
  @trim()
  @IsString()
  @Length(5, 32)
  phone?: string;

  @ApiPropertyOptional({ description: 'Move the member to another branch.' })
  @presentUnlessUndefined()
  @IsUUID()
  branchId?: string;
}

export const DEACTIVATE_STATUSES = [
  MemberStatus.INACTIVE,
  MemberStatus.SUSPENDED,
] as const;

export class DeactivateMemberDto {
  @ApiPropertyOptional({
    enum: DEACTIVATE_STATUSES,
    default: MemberStatus.INACTIVE,
  })
  @IsOptional()
  @IsIn(DEACTIVATE_STATUSES)
  status?: (typeof DEACTIVATE_STATUSES)[number];

  @ApiPropertyOptional({ example: 'Moved to another city' })
  @IsOptional()
  @trimToNull()
  @IsString()
  @MaxLength(300)
  reason?: string | null;
}

export class ReactivateMemberDto {
  @ApiPropertyOptional()
  @IsOptional()
  @trimToNull()
  @IsString()
  @MaxLength(300)
  reason?: string | null;
}

export const MEMBER_SORT_FIELDS = [
  'createdAt',
  'firstName',
  'lastName',
  'memberCode',
] as const;

export class ListMembersQueryDto {
  @ApiPropertyOptional({ default: 1, minimum: 1 })
  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(10_000)
  page: number = 1;

  @ApiPropertyOptional({ default: 20, minimum: 1, maximum: 100 })
  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(100)
  pageSize: number = 20;

  @ApiPropertyOptional({ description: 'Name, member code, phone or email' })
  @IsOptional()
  @trimToNull()
  @IsString()
  @MaxLength(100)
  q?: string | null;

  @ApiPropertyOptional({ enum: MemberStatus })
  @IsOptional()
  @IsEnum(MemberStatus)
  status?: MemberStatus;

  @ApiPropertyOptional()
  @IsOptional()
  @IsUUID()
  branchId?: string;

  @ApiPropertyOptional({
    description: 'Joined on/after (YYYY-MM-DD, gym timezone)',
  })
  @IsOptional()
  @Matches(DATE_ONLY, { message: 'joinedFrom must be YYYY-MM-DD' })
  joinedFrom?: string;

  @ApiPropertyOptional({
    description: 'Joined on/before (YYYY-MM-DD, gym timezone)',
  })
  @IsOptional()
  @Matches(DATE_ONLY, { message: 'joinedTo must be YYYY-MM-DD' })
  joinedTo?: string;

  @ApiPropertyOptional({ enum: MEMBER_SORT_FIELDS, default: 'createdAt' })
  @IsOptional()
  @IsIn(MEMBER_SORT_FIELDS)
  sortBy: (typeof MEMBER_SORT_FIELDS)[number] = 'createdAt';

  @ApiPropertyOptional({ enum: ['asc', 'desc'], default: 'desc' })
  @IsOptional()
  @IsIn(['asc', 'desc'])
  sortOrder: 'asc' | 'desc' = 'desc';
}

export class MemberStatsQueryDto {
  @ApiPropertyOptional()
  @IsOptional()
  @IsUUID()
  branchId?: string;
}

// ------------------------------------------------------------- responses

export class MemberBranchDto {
  @ApiProperty() id!: string;
  @ApiProperty() name!: string;
  @ApiProperty() code!: string;
}

export class MemberDto {
  @ApiProperty() id!: string;
  @ApiProperty({ example: 'M00042' }) memberCode!: string;
  @ApiProperty() firstName!: string;
  @ApiProperty() lastName!: string;
  @ApiProperty({ example: '+923001234567' }) phone!: string;
  @ApiProperty({ nullable: true, type: String }) email!: string | null;
  @ApiProperty({ nullable: true, enum: Gender }) gender!: Gender | null;
  @ApiProperty({ nullable: true, type: String, example: '1995-04-21' })
  dateOfBirth!: string | null;
  @ApiProperty({ nullable: true, type: String }) profileImageUrl!:
    string | null;
  @ApiProperty({ nullable: true, type: String }) addressLine!: string | null;
  @ApiProperty({ nullable: true, type: String }) city!: string | null;
  @ApiProperty({ nullable: true, type: String })
  emergencyContactName!: string | null;
  @ApiProperty({ nullable: true, type: String })
  emergencyContactPhone!: string | null;
  @ApiProperty({ nullable: true, type: String })
  emergencyContactRelation!: string | null;
  @ApiProperty({ nullable: true, type: String }) notes!: string | null;
  @ApiProperty({ enum: MemberStatus }) status!: MemberStatus;
  @ApiProperty({ nullable: true, type: String }) statusReason!: string | null;
  @ApiProperty({ nullable: true, type: String }) statusChangedAt!:
    string | null;
  @ApiProperty({ type: MemberBranchDto }) branch!: MemberBranchDto;
  @ApiProperty() createdAt!: string;
  @ApiProperty() updatedAt!: string;
}

export class MemberPageDto {
  @ApiProperty({ type: [MemberDto] }) items!: MemberDto[];
  @ApiProperty() page!: number;
  @ApiProperty() pageSize!: number;
  @ApiProperty() total!: number;
  @ApiProperty() totalPages!: number;
}

export class MemberStatsDto {
  @ApiProperty() total!: number;
  @ApiProperty() active!: number;
  @ApiProperty() inactive!: number;
  @ApiProperty() suspended!: number;
  @ApiProperty({
    description: 'Joined since the 1st of this month (gym timezone)',
  })
  newThisMonth!: number;
}

export class DuplicateMatchDto {
  @ApiProperty() id!: string;
  @ApiProperty() memberCode!: string;
  @ApiProperty({
    nullable: true,
    type: String,
    description: 'Null when the match is in a branch the caller cannot access.',
  })
  name!: string | null;
  @ApiProperty({ type: [String], enum: ['phone', 'email'] })
  matchedOn!: ('phone' | 'email')[];
}
